package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Controller behavior that spans several parts (recording + device), run against the demo Volcano. */
class VapoControllerTest {

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    private fun demoVolcano() = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)

    @Test
    fun recordingStopsWhenHeaterGoesOffIfEnabled() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, recordStopOnHeaterOff = { true }, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        c.startRecording()
        advanceTimeBy(500)
        c.command { setTargetTemp(180.0) }
        c.toggleHeater() // on
        advanceTimeBy(60_000) // heats up (demo: 5 °C/s) and reports "reached"
        c.toggleHeater() // off → recording ends by itself
        advanceTimeBy(2_000)

        assertIs<RecorderState.Idle>(c.recorder.state.value)
        val draft = assertNotNull(c.autoRecorded.value)
        assertEquals(listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = true)), draft.steps)
        c.consumeAutoRecorded()
        assertNull(c.autoRecorded.value)
        c.disconnect()
    }

    /** The refusal is told on every page, and a pump running by hand keeps its stop time (inbox/vapo-app#140). */
    @Test
    fun aWorkflowWithAnUnknownStepIsRefusedWithAMessage() = runTest {
        val c = VapoController(
            DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope,
            manualPumpLimitMs = { 10_000 }, clock = { testScheduler.currentTime },
        )
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        c.togglePump()
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        assertTrue(device.state.value.pumpOn)

        val unknown = WorkflowStep.Unknown(JsonObject(mapOf("type" to JsonPrimitive("fanStop"))))
        c.startWorkflow(Workflow(id = "newer", name = "Neu", steps = listOf(unknown)))
        advanceTimeBy(1_000)
        assertEquals(AppMessage.WorkflowNotUnderstood("Neu"), c.message.value)
        assertIs<RunState.Idle>(c.workflowRunner.state.value)

        assertTrue(device.state.value.pumpOn)
        advanceTimeBy(10_000)
        assertFalse(device.state.value.pumpOn, "the pump stops at its time")
        c.disconnect()
    }

    /**
     * Connection that fails the first [failures] connect attempts, then behaves like the demo Volcano.
     * Simulates a device that is out of reach or still switched off.
     */
    private class FlakyConnection(private val delegate: BleConnection, private var failures: Int) : BleConnection by delegate {
        var attempts = 0
        fun failAgain(n: Int) {
            failures = n
        }
        override suspend fun connect() {
            attempts++
            if (failures-- > 0) throw sunny.app.sb.vapo.ble.BleException("out of reach")
            delegate.connect()
        }
    }

    @Test
    fun retriesInTheBackgroundAndAppliesPresetTarget() = runTest {
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val flaky = FlakyConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS), failures = 2)
        val platform = object : BlePlatform {
            override val scanner = demo.scanner
            override fun connectionTo(address: String): BleConnection = flaky
        }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(500)
        val device = assertNotNull(c.activeDevice.value)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Disconnected, device.connectionState.value)
        assertEquals(3, c.retryInSec.value) // first pause 3 s
        // Automatic attempts fail quietly (the indicator shows it), no message
        assertNull(c.message.value)

        // Chosen while not connected: kept as preset
        c.setTarget(195.0)
        advanceTimeBy(100)
        assertEquals(195.0, c.presetTarget.value)

        advanceTimeBy(10_000) // 3 s + 5 s pauses, third attempt succeeds
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertEquals(3, flaky.attempts)
        assertNull(c.retryInSec.value)
        // The preset was sent on connect (the Volcano is read back after the write)
        assertEquals(195.0, device.state.value.targetTemp)
        assertNull(c.presetTarget.value)

        // A dropped connection is reconnected right away
        flaky.disconnect()
        advanceTimeBy(2_000)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)

        // "Connect now" reports its failure
        flaky.disconnect()
        flaky.failAgain(1)
        c.reconnect()
        advanceTimeBy(500)
        assertIs<AppMessage.ConnectFailed>(c.message.value)
        advanceTimeBy(5_000)

        // "Disconnect" stops the loop for good
        c.disconnect()
        advanceTimeBy(30_000)
        assertNull(c.activeDevice.value)
        assertEquals(6, flaky.attempts)
    }

    /**
     * Issue #10: while Bluetooth is off the loop makes no attempts (and shows no countdown); when it
     * is back the device is looked for once and connected right away, without the grown pauses.
     */
    @Test
    fun waitsForBluetoothAndConnectsRightAwayWhenItIsBack() = runTest {
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val flaky = FlakyConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS), failures = 0)
        val bluetooth = kotlinx.coroutines.flow.MutableStateFlow(false)
        var scans = 0
        val platform = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow {
                    scans++
                    kotlinx.coroutines.delay(200)
                    emit(BleAdvertisement("AA:BB:CC:DD:EE:FF", "S&B VOLCANO H", -60))
                    awaitCancellation()
                }
            }
            override fun connectionTo(address: String): BleConnection = flaky
            override val bluetoothOn = bluetooth
            // Like Android after a Bluetooth restart: the device has to be seen again
            override fun knows(address: String) = false
        }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(FoundDevice("AA:BB:CC:DD:EE:FF", "S&B VOLCANO H", -60, DeviceModel.VolcanoHybrid))

        // Bluetooth off: no attempts and no countdown, only "waiting for Bluetooth"
        advanceTimeBy(60_000)
        val device = assertNotNull(c.activeDevice.value)
        assertEquals(0, flaky.attempts)
        assertEquals(true, c.waitingForBluetooth.value)
        assertNull(c.retryInSec.value)

        // Bluetooth on: settle time + short scan, then connected at once
        bluetooth.value = true
        advanceTimeBy(2_500)
        assertEquals(false, c.waitingForBluetooth.value)
        assertEquals(1, scans)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertEquals(1, flaky.attempts)

        // Bluetooth off while connected (the platform drops the link): wait again, no attempts
        bluetooth.value = false
        flaky.disconnect()
        advanceTimeBy(30_000)
        assertEquals(true, c.waitingForBluetooth.value)
        assertEquals(1, flaky.attempts)

        // Failing attempts after Bluetooth is back: switching it off stops the countdown
        flaky.failAgain(10)
        bluetooth.value = true
        advanceTimeBy(2_500)
        assertEquals(2, flaky.attempts)
        assertNotNull(c.retryInSec.value)
        bluetooth.value = false
        advanceTimeBy(1_500)
        assertNull(c.retryInSec.value)
        assertEquals(true, c.waitingForBluetooth.value)

        c.disconnect()
        assertEquals(false, c.waitingForBluetooth.value)
    }

    /**
     * Connection that only works once its device was seen in a scan, like a random static address
     * the Android stack does not know yet (the attempt by the bare address runs into the timeout).
     */
    private class NeedsScanConnection(private val delegate: BleConnection, private val known: Set<String>, private val address: String) : BleConnection by delegate {
        var attempts = 0
        override suspend fun connect() {
            attempts++
            if (address !in known)
                throw sunny.app.sb.vapo.ble.BleException("Timeout while connecting")
            delegate.connect()
        }
    }

    /**
     * A device the platform has not seen yet is looked for before the first attempt (2026-12-06: the
     * Venty, connected from the list right after the app started, timed out twice and connected only
     * after the short scan that used to come after two failures).
     */
    @Test
    fun looksForAnUnknownDeviceBeforeTheFirstAttempt() = runTest {
        val address = "AA:BB:CC:DD:EE:FF"
        val known = mutableSetOf<String>()
        var scans = 0
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val connection = NeedsScanConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS), known, address)
        val platform = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow {
                    scans++
                    kotlinx.coroutines.delay(300)
                    known += address
                    emit(BleAdvertisement(address, "S&B VOLCANO H", -60))
                    awaitCancellation()
                }
            }
            override fun connectionTo(address: String): BleConnection = connection
            override fun knows(address: String) = address in known
        }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(FoundDevice(address, "S&B VOLCANO H", -60, DeviceModel.VolcanoHybrid))

        // One short scan, then the first attempt works
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertEquals(1, scans)
        assertEquals(1, connection.attempts)

        // A known device reconnects after a drop without scanning again
        connection.disconnect()
        advanceTimeBy(2_000)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertEquals(1, scans)
        assertEquals(2, connection.attempts)
        c.disconnect()
    }

    @Test
    fun demoDevicesDoNotWaitForBluetooth() = runTest {
        val bluetooth = kotlinx.coroutines.flow.MutableStateFlow(false)
        val real = object : BlePlatform {
            override val scanner = noHardware.scanner
            override fun connectionTo(address: String): BleConnection = error("no hardware")
            override val bluetoothOn = bluetooth
        }
        val c = VapoController(DemoBlePlatform(real, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, c.activeDevice.value?.connectionState?.value)
        assertEquals(false, c.waitingForBluetooth.value)
        c.disconnect()
    }

    @Test
    fun heaterGoesOffSomeMinutesAfterTheRun() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        c.toggleHeater() // on
        advanceTimeBy(1_000)
        val w = sunny.app.sb.vapo.workflow.Workflow(id = "w", name = "W", steps = listOf(WorkflowStep.Wait(5)), heaterOffAtEnd = true)
        c.startThenHeaterOff(w, minutes = 1)
        advanceTimeBy(10_000) // run is over, the heater stays on despite heaterOffAtEnd
        val device = assertNotNull(c.activeDevice.value)
        assertEquals(true, device.state.value.heaterOn)
        assertNotNull(c.heaterOffInSec.value)
        advanceTimeBy(62_000)
        assertEquals(false, device.state.value.heaterOn)
        assertNull(c.heaterOffInSec.value)
        assertEquals(1, c.lastHeaterOffDelayMin)
        c.disconnect()
    }

    @Test
    fun recordingKeepsRunningWhenOptionIsOff() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, recordStopOnHeaterOff = { false }, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        c.startRecording()
        advanceTimeBy(500)
        c.toggleHeater()
        advanceTimeBy(5_000)
        c.toggleHeater()
        advanceTimeBy(2_000)
        assertIs<RecorderState.Recording>(c.recorder.state.value)
        assertNull(c.autoRecorded.value)
        c.recorder.discard()
        c.disconnect()
    }

    /** Demo Volcano behind a [FlakyConnection], running a workflow with "heater off at the end" that loses the connection. */
    private suspend fun kotlinx.coroutines.test.TestScope.interruptedRun(): Triple<VapoController, FlakyConnection, sunny.app.sb.vapo.device.Vaporizer> {
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val flaky = FlakyConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS), failures = 0)
        val platform = object : BlePlatform {
            override val scanner = demo.scanner
            override fun connectionTo(address: String): BleConnection = flaky
        }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        val workflow = Workflow(
            name = "Off at end",
            steps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false), WorkflowStep.Wait(600)),
            heaterOffAtEnd = true,
        )
        c.startWorkflow(workflow)
        advanceTimeBy(2_000)
        assertTrue(device.state.value.heaterOn)
        // The connection drops and the first attempt to come back fails (device out of reach)
        flaky.failAgain(1)
        flaky.disconnect()
        advanceTimeBy(500)
        assertIs<RunState.Failed>(c.workflowRunner.state.value)
        assertTrue(c.owedOff.isOwed(device.address, SwitchPart.Heater))
        return Triple(c, flaky, device)
    }

    @Test
    fun reconnectSwitchesOffTheHeaterOfAnInterruptedWorkflow() = runTest {
        val (c, _, device) = interruptedRun()
        advanceTimeBy(10_000) // 3 s pause, then the next attempt connects
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertFalse(device.state.value.heaterOn)
        assertFalse(c.owedOff.isOwed(device.address, SwitchPart.Heater))
        c.disconnect()
    }

    @Test
    fun heaterCommandOfTheUserOnlyCountsWhileConnected() = runTest {
        val (c, _, device) = interruptedRun()
        // While disconnected "heater on" cannot be sent: refused, and the switch-off stays owed (#134)
        c.setHeaterOn(true)
        assertEquals(AppMessage.NoDevice, c.message.value)
        advanceTimeBy(10_000)
        assertEquals(sunny.app.sb.vapo.ble.ConnectionState.Connected, device.connectionState.value)
        assertFalse(device.state.value.heaterOn)
        // Asked for again with the connection: stays on
        c.setHeaterOn(true)
        advanceTimeBy(10_000)
        assertTrue(device.state.value.heaterOn)
        c.disconnect()
    }
}
