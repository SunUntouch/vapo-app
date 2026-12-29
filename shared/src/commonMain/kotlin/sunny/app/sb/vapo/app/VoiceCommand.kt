package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.workflow.Workflow

/**
 * A spoken command, understood in German and English. Produced by [parseVoiceCommand] from the
 * text of the platform speech recognition; executed by [VapoController.runVoice].
 */
sealed interface VoiceCommand {
    /** Absolute target temperature, already converted to °C. */
    data class SetTarget(val celsius: Double) : VoiceCommand
    /** Relative change in degrees of the display unit ("5 Grad wärmer"). */
    data class StepTarget(val delta: Int) : VoiceCommand
    data class Heater(val on: Boolean) : VoiceCommand
    data class Pump(val on: Boolean) : VoiceCommand
    data class StartWorkflow(val workflowId: String) : VoiceCommand
    /** "Stopp": cancels a running workflow and switches the pump off. */
    data object Stop : VoiceCommand
}

/**
 * Executes a spoken command ([parseVoiceCommand]) on the active device and reports what was
 * heard as a message, so a misunderstanding is visible. Without a device nothing can run (the app was started anew
 * while it listened): then it says that instead of repeating the command as if it had worked.
 */
fun VapoController.runVoice(text: String, workflows: List<Workflow>, unit: TempUnit) {
    val cmd = parseVoiceCommand(text, workflows, unit)
    val device = activeDevice.value
    report(
        when {
            device == null && cmd != null -> AppMessage.NoDevice
            device != null && cmd is VoiceCommand.Pump && Capability.Pump !in device.capabilities -> AppMessage.NoPump(device.model)
            else -> AppMessage.VoiceHeard(text, cmd != null)
        },
    )
    if (device == null)
        return
    when (cmd) {
        null -> Unit
        is VoiceCommand.SetTarget -> setTarget(cmd.celsius)
        is VoiceCommand.StepTarget -> stepTarget(cmd.delta, unit)
        is VoiceCommand.Heater -> setHeaterOn(cmd.on)
        is VoiceCommand.Pump -> if (Capability.Pump in device.capabilities) setPumpManual(cmd.on)
        is VoiceCommand.StartWorkflow -> workflows.firstOrNull { it.id == cmd.workflowId }?.let { startWorkflow(it) }
        VoiceCommand.Stop -> {
            afterConnecting.cancel()
            workflowRunner.cancel()
            if (Capability.Pump in device.capabilities)
                setPumpManual(false)
        }
    }
}

/** Like [VapoController.runVoice], with numbers in the unit the app shows for the active device. */
fun VapoController.runVoice(text: String, workflows: List<Workflow>, settings: AppSettings) =
    runVoice(text, workflows, TempUnit.resolve(settings.tempUnit, activeDevice.value?.state?.value?.fahrenheit))

private val OFF_WORDS = setOf("aus", "ausschalten", "abschalten", "stopp", "stop", "stoppen", "off", "beenden")
private val UP_WORDS = setOf("waermer", "hoeher", "heisser", "plus", "rauf", "warmer", "hotter", "higher", "up")
private val DOWN_WORDS = setOf("kaelter", "kuehler", "niedriger", "minus", "runter", "cooler", "colder", "lower", "down")
private val PUMP_WORDS = setOf("pumpe", "pumpen", "pump", "luft", "air", "fan")
private val HEATER_WORDS = setOf("heizung", "heizen", "heater", "heat", "heating")
private val STOP_WORDS = setOf("stopp", "stop", "abbrechen", "abbruch", "cancel", "halt")
/** Shorter workflow names are too likely to be part of an ordinary word. */
private const val MIN_NAME_LENGTH = 3
private val NUMBER = Regex("""\d+(?:[.,]\d+)?""")

/** Lower case, umlauts spelled out, punctuation removed: "Wärmer!" → "waermer". */
internal fun normalizeSpeech(text: String): String =
    text.lowercase()
        .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
        .replace(Regex("""[^\p{L}\d.,\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

/**
 * Understands [text] or returns null. [unit] is the display unit for numbers without "Celsius" or
 * "Fahrenheit". Workflow names win over the single keywords, so "Starte Ballon-Treppe" starts the
 * workflow instead of the pump.
 */
fun parseVoiceCommand(text: String, workflows: List<Workflow>, unit: TempUnit): VoiceCommand? {
    val t = normalizeSpeech(text)
    if (t.isEmpty())
        return null
    val words = t.split(' ').toSet()
    val off = words.hasAny(OFF_WORDS)
    val number = NUMBER.find(t)?.value?.replace(',', '.')?.toDoubleOrNull()
    return matchWorkflow(t, workflows)
        ?: matchSwitch(words, off, number)
        ?: matchTemperature(words, number, unit)
        ?: matchStop(words, off)
}

private fun Set<String>.hasAny(vocabulary: Set<String>) = any { it in vocabulary }

/** 1. A workflow name (the longest one that fits, ignoring dashes and spaces). */
private fun matchWorkflow(t: String, workflows: List<Workflow>): VoiceCommand? {
    val compact = t.replace(" ", "")
    return workflows
        .filter { w -> normalizeSpeech(w.name).replace(" ", "").let { it.length >= MIN_NAME_LENGTH && compact.contains(it) } }
        .maxByOrNull { it.name.length }
        ?.let { VoiceCommand.StartWorkflow(it.id) }
}

/** 2. Pump and heater by keyword; a heater word with a number is a temperature instead. */
private fun matchSwitch(words: Set<String>, off: Boolean, number: Double?): VoiceCommand? = when {
    words.hasAny(PUMP_WORDS) -> VoiceCommand.Pump(on = !off)
    words.hasAny(HEATER_WORDS) && number == null -> VoiceCommand.Heater(on = !off)
    else -> null
}

/** 3. Relative or absolute temperature; "up"/"down" without a number is one degree. */
private fun matchTemperature(words: Set<String>, number: Double?, unit: TempUnit): VoiceCommand? {
    val up = words.hasAny(UP_WORDS)
    val down = words.hasAny(DOWN_WORDS)
    return when {
        number == null && up -> VoiceCommand.StepTarget(1)
        number == null && down -> VoiceCommand.StepTarget(-1)
        number == null -> null
        down -> VoiceCommand.StepTarget(-number.toInt())
        up -> VoiceCommand.StepTarget(number.toInt())
        else -> VoiceCommand.SetTarget(spokenUnit(words, unit).toC(number))
    }
}

/** The unit named in the sentence, else the display [unit]. */
private fun spokenUnit(words: Set<String>, unit: TempUnit): TempUnit = when {
    "fahrenheit" in words -> TempUnit.Fahrenheit
    "celsius" in words -> TempUnit.Celsius
    else -> unit
}

/** 4. Bare "stop" / "aus". */
private fun matchStop(words: Set<String>, off: Boolean): VoiceCommand? = when {
    words.hasAny(STOP_WORDS) -> VoiceCommand.Stop
    off -> VoiceCommand.Heater(on = false)
    else -> null
}
