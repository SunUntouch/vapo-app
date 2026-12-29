package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.workflow.Workflow

/** Spoken commands in German and English, as the speech recognition writes them. */
class VoiceCommandTest {

    private val stairs = Workflow(id = "s", name = "Ballon-Treppe")
    private val list = listOf(stairs, Workflow(id = "q", name = "Quick"))
    private fun p(text: String, unit: TempUnit = TempUnit.Celsius) = parseVoiceCommand(text, list, unit)

    @Test
    fun temperatures() {
        assertEquals(VoiceCommand.SetTarget(185.0), p("185 Grad"))
        assertEquals(VoiceCommand.SetTarget(185.5), p("Auf 185,5 Grad"))
        assertEquals(VoiceCommand.SetTarget(190.0), p("set to 190 degrees"))
        assertEquals(VoiceCommand.SetTarget(180.0), p("356 Fahrenheit"))
        assertEquals(VoiceCommand.SetTarget(180.0), p("356", TempUnit.Fahrenheit))
        assertEquals(VoiceCommand.SetTarget(180.0), p("Heizung auf 180"))
        assertEquals(VoiceCommand.StepTarget(5), p("5 Grad wärmer"))
        assertEquals(VoiceCommand.StepTarget(-3), p("3 degrees cooler"))
        assertEquals(VoiceCommand.StepTarget(1), p("Wärmer"))
    }

    @Test
    fun switches() {
        assertEquals(VoiceCommand.Pump(true), p("Pumpe an"))
        assertEquals(VoiceCommand.Pump(false), p("Pumpe aus"))
        assertEquals(VoiceCommand.Pump(true), p("pump on"))
        assertEquals(VoiceCommand.Heater(false), p("Heizung aus"))
        assertEquals(VoiceCommand.Heater(true), p("Heizung an"))
        assertEquals(VoiceCommand.Heater(false), p("heater off"))
        assertEquals(VoiceCommand.Stop, p("Stopp!"))
        assertEquals(VoiceCommand.Stop, p("Abbrechen"))
    }

    @Test
    fun workflowsWinOverKeywords() {
        // "Ballon" alone is not a pump word, the workflow name matches without the dash
        assertEquals(VoiceCommand.StartWorkflow("s"), p("Starte Ballon Treppe"))
        assertEquals(VoiceCommand.StartWorkflow("q"), p("start quick"))
        assertNull(p("Hallo Welt"))
        assertNull(p(""))
    }

    @Test
    fun workflowNameRules() {
        val long = Workflow(id = "l", name = "Quick Stairs")
        val short = Workflow(id = "x", name = "Up")
        val both = listOf(Workflow(id = "q", name = "Quick"), long, short)
        // The longest fitting name wins
        assertEquals(VoiceCommand.StartWorkflow("l"), parseVoiceCommand("start quick stairs", both, TempUnit.Celsius))
        // Names shorter than three letters never match, "up" stays a temperature word
        assertEquals(VoiceCommand.StepTarget(1), parseVoiceCommand("up", both, TempUnit.Celsius))
    }

    @Test
    fun edgeCasesOfTheKeywordOrder() {
        // Down without a number is one degree
        assertEquals(VoiceCommand.StepTarget(-1), p("Kälter"))
        // Up and down without a number: up is checked first
        assertEquals(VoiceCommand.StepTarget(1), p("up down"))
        // Up and down with a number: down wins
        assertEquals(VoiceCommand.StepTarget(-4), p("4 up down"))
        // A fraction is cut for a step
        assertEquals(VoiceCommand.StepTarget(2), p("2,7 Grad wärmer"))
        // "Celsius" overrides a Fahrenheit display unit
        assertEquals(VoiceCommand.SetTarget(180.0), p("180 Celsius", TempUnit.Fahrenheit))
        // A pump word wins over a number and over "stop"
        assertEquals(VoiceCommand.Pump(true), p("Pumpe 30"))
        assertEquals(VoiceCommand.Pump(false), p("stop pump"))
        // A bare "aus" switches the heater off, a bare "stop" stops
        assertEquals(VoiceCommand.Heater(false), p("aus"))
        assertEquals(VoiceCommand.Stop, p("stop"))
        assertEquals(VoiceCommand.Heater(false), p("beenden"))
        // Only punctuation is nothing
        assertNull(p("?!"))
    }
}
