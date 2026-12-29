package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import sunny.app.sb.vapo.app.TempSample
import sunny.app.sb.vapo.app.addHeatSample
import sunny.app.sb.vapo.app.estimateHeatSeconds
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.util.formatDurationReadable
import sunny.app.sb.vapo.util.withUnit

/** The heater counts as cooling down when the current temperature is this far above the target. */
private const val COOLING_MARGIN = 2

/**
 * The status sentence above the dial of the control page.
 *
 * @property tone color of the sentence
 * @property cooling the device is cooling down to a lower target: an arrow down instead of the flame
 */
data class ControlSentence(val tone: StatusTone, val text: String, val cooling: Boolean = false) {
    /** The icon in front of the sentence. */
    val icon: ImageVector? get() = if (cooling) VapoIcons.ArrowDownward else tone.icon()
}

/**
 * The device state that [controlSentence] and [dialStateLine] put into words. Temperatures are whole
 * numbers in the display unit; all times in seconds.
 *
 * @property current current temperature, null if the device reports none (Venty)
 * @property etaSec estimated seconds until the target ([sunny.app.sb.vapo.app.estimateHeatSeconds]), null = unknown
 * @property pumpLeftSec seconds until the pump stops by itself (balloon limit), null = no limit
 * @property offInSec seconds until the heater switches off (app delay or device auto-off), null = none shown
 */
data class SentenceInput(
    val connected: Boolean,
    val heaterOn: Boolean,
    val pumpOn: Boolean,
    val ready: Boolean,
    val current: Int?,
    val target: Int,
    val etaSec: Int?,
    val pumpLeftSec: Int?,
    val offInSec: Int?,
) {
    /** Cooling down to a lower target. A reached target stays "ready" through an overshoot (see VolcanoDevice), so it never counts as cooling. */
    val cooling: Boolean get() = !ready && current != null && current > target + COOLING_MARGIN
}

/**
 * What the device is doing, as one sentence with its tone. Pure, so every state can be tested.
 *
 * Temperatures are whole numbers in the display unit ([unit] is its symbol); all times in seconds.
 *
 * | State          | Tone    | Example (EN)                                   |
 * |----------------|---------|------------------------------------------------|
 * | not connected  | Neutral | Target 190 °C is set when connected            |
 * | heater + pump  | Mix     | Pump running · 12 s left · heating to 190 °C   |
 * | pump only      | Air     | Pump running · Heater off                      |
 * | heater off     | Neutral | Heater off · now 168 °C                        |
 * | ready          | Ready   | Ready · 190 °C · off in 4:30                   |
 * | cooling down   | Neutral | Cooling to 180 °C (arrow down)                 |
 * | heating        | Heat    | Heating to 190 °C · about 45 s left            |
 *
 * @param input the device state, see [SentenceInput]
 * @param unit symbol of the display unit
 */
fun controlSentence(input: SentenceInput, unit: String, s: Strings): ControlSentence = with(input) {
    val targetText = withUnit(target, unit)
    val pumpLeft = pumpLeftSec?.let { s.sentenceLeft(formatDurationReadable(it)) }
    val autoOff = offInSec?.let { s.autoOffInShort(formatDuration(it)) }.orEmpty()
    when {
        !connected ->
            ControlSentence(StatusTone.Neutral, s.sentencePreset(targetText))
        heaterOn && pumpOn ->
            ControlSentence(
                StatusTone.Mix,
                joined(s.sentencePump, pumpLeft, if (cooling) s.sentencePumpCooling(targetText) else s.sentencePumpHeater(targetText, ready)),
            )
        pumpOn ->
            ControlSentence(StatusTone.Air, joined(s.sentencePump, pumpLeft, s.sentenceHeaterOff))
        !heaterOn ->
            ControlSentence(StatusTone.Neutral, joined(s.sentenceHeaterOff, current?.let { s.sentenceNow(withUnit(it, unit)) }))
        cooling ->
            ControlSentence(StatusTone.Neutral, s.sentenceCooling(targetText) + autoOff, cooling = true)
        ready ->
            ControlSentence(StatusTone.Ready, s.sentenceReady(targetText) + autoOff)
        else ->
            ControlSentence(StatusTone.Heat, joined(s.sentenceHeating(targetText), etaSec?.let { s.sentenceEta(formatDurationReadable(it)) }) + autoOff)
    }
}

/**
 * The short state line inside the dial (inbox/vapo-app#58, variant B): the same states and tones as
 * [controlSentence], but without the target, which the dial already shows as "Target 185 °C". The
 * full sentence stays for the screen reader and the bar layout.
 *
 * | State          | Tone    | Example (EN)                |
 * |----------------|---------|-----------------------------|
 * | not connected  | Neutral | set when connected          |
 * | heater + pump  | Mix     | Pump · 18 s left            |
 * | pump only      | Air     | Pump · Heater off           |
 * | heater off     | Neutral | Heater off                  |
 * | ready          | Ready   | ready · off in 4:30         |
 * | cooling down   | Neutral | cooling … (arrow down)      |
 * | heating        | Heat    | about 1 min to ready        |
 *
 * Parameters as in [controlSentence].
 */
fun dialStateLine(input: SentenceInput, s: Strings): ControlSentence = with(input) {
    val pumpLeft = pumpLeftSec?.let { s.sentenceLeft(formatDurationReadable(it)) }
    // Without a limit the pump just "runs"; with one, its countdown says enough
    val pump = if (pumpLeft != null) joined(s.dialPump, pumpLeft) else s.sentencePump
    val autoOff = offInSec?.let { s.autoOffInShort(formatDuration(it)) }.orEmpty()
    when {
        !connected ->
            ControlSentence(StatusTone.Neutral, s.dialPreset)
        heaterOn && pumpOn ->
            ControlSentence(StatusTone.Mix, pump)
        pumpOn ->
            ControlSentence(StatusTone.Air, joined(if (pumpLeft != null) pump else s.dialPump, s.sentenceHeaterOff))
        !heaterOn ->
            ControlSentence(StatusTone.Neutral, s.sentenceHeaterOff)
        cooling ->
            ControlSentence(StatusTone.Neutral, s.dialCooling + autoOff, cooling = true)
        ready ->
            ControlSentence(StatusTone.Ready, s.dialReady + autoOff)
        else ->
            ControlSentence(StatusTone.Heat, etaSec?.let { s.dialEta(formatDurationReadable(it)) } ?: s.dialHeatingUp)
    }
}

/** The parts that are present, joined by " · ". */
private fun joined(vararg parts: String?): String = parts.filterNotNull().joinToString(" · ")

/**
 * Seconds until [targetC] is reached while [heating], from the readings of [currentC] (°C) since the
 * heater went on ([estimateHeatSeconds]). Collects a reading whenever the temperature changes, on
 * the same wall clock as the session recorder; forgets them when heating stops. Null without an
 * estimate, e.g. on the Venty, which reports no current temperature.
 */
@Composable
fun rememberHeatEta(heating: Boolean, currentC: Double?, targetC: Double): Int? {
    var samples by remember { mutableStateOf(emptyList<TempSample>()) }
    LaunchedEffect(heating, currentC) {
        samples = if (!heating || currentC == null) emptyList()
        else addHeatSample(samples, TempSample(currentTimeMillis(), currentC))
    }
    return remember(samples, targetC) { estimateHeatSeconds(samples, targetC) }
}
