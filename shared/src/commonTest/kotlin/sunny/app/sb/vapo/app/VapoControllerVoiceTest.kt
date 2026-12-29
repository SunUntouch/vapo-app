package sunny.app.sb.vapo.app

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Spoken commands ([VapoController.runVoice]) against the demo Volcano: heater, pump, target, stop. */
class VapoControllerVoiceTest {

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    private fun demoVolcano() = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)

    private val pumping = Workflow(id = "p", name = "Pumpe lang", steps = listOf(WorkflowStep.Pump(60)), heaterOffAtEnd = false)

    @Test
    fun voiceSwitchesHeaterPumpAndTarget() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)

        c.runVoice("Heizung an", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertTrue(device.state.value.heaterOn)
        assertEquals(AppMessage.VoiceHeard("Heizung an", true), c.message.value)

        c.runVoice("185 Grad", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertEquals(185.0, device.state.value.targetTemp)

        c.runVoice("Pumpe an", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertTrue(device.state.value.pumpOn)
        c.runVoice("Pumpe aus", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertFalse(device.state.value.pumpOn)

        c.runVoice("Heizung aus", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertFalse(device.state.value.heaterOn)
        c.disconnect()
    }

    /** Heard numbers are in the unit the app shows, also when no page is there to say which one (inbox/vapo-app#145). */
    @Test
    fun numbersAreInTheUnitOfTheSettings() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.runVoice("374 degrees", emptyList(), AppSettings(tempUnit = TempUnitSetting.Fahrenheit))
        advanceTimeBy(2_000)
        assertEquals(190.0, device.state.value.targetTemp)
        c.runVoice("185 Grad", emptyList(), AppSettings(tempUnit = TempUnitSetting.Device))
        advanceTimeBy(2_000)
        assertEquals(185.0, device.state.value.targetTemp)
        c.disconnect()
    }

    /** The app was started anew while it listened: nothing is connected, so nothing is confirmed (inbox/vapo-app#145). */
    @Test
    fun withoutADeviceACommandIsNotConfirmed() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        for (command in listOf("Heizung an", "185 Grad", "Pumpe an", "Starte Pumpe lang", "Stopp")) {
            c.clearMessage()
            c.runVoice(command, listOf(pumping), TempUnit.Celsius)
            assertEquals(AppMessage.NoDevice, c.message.value, command)
        }
        c.runVoice("bla bla", emptyList(), TempUnit.Celsius)
        assertEquals(AppMessage.VoiceHeard("bla bla", false), c.message.value)
    }

    @Test
    fun aDeviceWithoutPumpSaysSo() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -45, DeviceModel.Venty))
        advanceTimeBy(2_000)
        for (command in listOf("Pumpe an", "pump off")) {
            c.clearMessage()
            c.runVoice(command, emptyList(), TempUnit.Celsius)
            assertEquals(AppMessage.NoPump(DeviceModel.Venty), c.message.value, command)
        }
        c.runVoice("heater on", emptyList(), TempUnit.Celsius)
        assertEquals(AppMessage.VoiceHeard("heater on", true), c.message.value)
        c.disconnect()
    }

    @Test
    fun unknownSpeechChangesNothingButIsReported() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        val before = device.state.value

        c.runVoice("bla bla", emptyList(), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertEquals(AppMessage.VoiceHeard("bla bla", false), c.message.value)
        assertEquals(before.heaterOn, device.state.value.heaterOn)
        assertEquals(before.pumpOn, device.state.value.pumpOn)
        c.disconnect()
    }

    @Test
    fun stopCancelsTheRunningWorkflowAndThePump() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)

        c.runVoice("Starte Pumpe lang", listOf(pumping), TempUnit.Celsius)
        advanceTimeBy(5_000)
        assertIs<RunState.Running>(c.workflowRunner.state.value)
        assertTrue(device.state.value.pumpOn)

        c.runVoice("Stopp!", listOf(pumping), TempUnit.Celsius)
        advanceTimeBy(2_000)
        assertFalse(c.workflowRunner.state.value is RunState.Running)
        assertFalse(device.state.value.pumpOn)
        c.disconnect()
    }
}
