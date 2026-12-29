package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.testing.ControllerTrace
import sunny.app.sb.vapo.testing.ControllerTrace.Companion.FOUND_VENTY
import sunny.app.sb.vapo.testing.ControllerTrace.Companion.FOUND_VOLCANO
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The order of what the controller does where it hands over between its parts: connecting again, leaving a device,
 * the end of the app, the guided tour. Each test compares the whole way ([ControllerTrace]) with the one before
 * the split of the class (inbox/vapo-app#83). A difference is not always an error, but always worth a look: the
 * device must be told "off" before its connection closes, and nothing may reach the wrong device.
 */
class ControllerOrderTest {
    private val pumping = workflow("Pump", WorkflowStep.Pump(600))
    private val short = workflow("Short", WorkflowStep.Wait(3))

    private fun workflow(name: String, second: WorkflowStep) =
        Workflow(id = name, name = name, steps = listOf(WorkflowStep.SetTarget(200.0, waitUntilReached = false), second), heaterOffAtEnd = true)

    private fun TestScope.trace(pumpLimitMs: Long? = null) = ControllerTrace(this, pumpLimitMs = pumpLimitMs).also { runCurrent() }

    private fun ControllerTrace.assertWay(expected: String) = assertEquals(expected.trimIndent(), text())

    @Test
    fun connectsAgainAndSendsTheTargetChosenMeanwhile() = runTest {
        val t = trace()
        t.volcano.failConnects = 1
        t.act("connect", 500) { connect(FOUND_VOLCANO) }
        t.act("target", 4_000) { setTarget(195.0) }
        t.volcano.drop()
        t.volcano.failConnects = 1
        t.act("connect now", 1_500) { reconnect() }
        t.act("disconnect", 10_000) { disconnect() }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            0 retry in: 3
            500 > target
            500 preset: 195.0
            1000 retry in: 2
            2000 retry in: 1
            3000 retry in: null
            3000 volcano connect
            3300 volcano connected
            3300 volcano write Target temp 9e 07 00 00
            3320 preset: null
            4500 > volcano drops
            4500 > connect now
            4500 choices: 2
            4500 volcano connect
            4500 message: ConnectFailed(detail=out of reach)
            4500 retry in: 3
            5500 retry in: 2
            6000 > disconnect
            6000 choices: 3
            6000 retry in: null
            6000 closing: VOLCANO
            6000 active: null
            6000 closing: null
            6000 volcano disconnect
        """)
    }

    @Test
    fun waitsForBluetooth() = runTest {
        val t = trace()
        t.bluetooth.value = false
        t.knowsDevices = false
        t.act("connect", 5_000) { connect(FOUND_VOLCANO) }
        t.act("connect now", 5_000) { reconnect() }
        t.volcano.failConnects = 1
        t.act("Bluetooth on", 3_000) { t.bluetooth.value = true }
        t.act("Bluetooth off", 3_000) { t.bluetooth.value = false }
        t.act("Bluetooth on", 3_000) { t.bluetooth.value = true }
        t.act("disconnect", 1_000) { disconnect() }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 waiting for Bluetooth: true
            5000 > connect now
            5000 choices: 2
            5000 waiting for Bluetooth: false
            5000 waiting for Bluetooth: true
            10000 > Bluetooth on
            10000 waiting for Bluetooth: false
            11500 scan
            11700 volcano connect
            11700 retry in: 3
            12700 retry in: 2
            13000 > Bluetooth off
            13700 retry in: null
            13700 waiting for Bluetooth: true
            16000 > Bluetooth on
            16000 waiting for Bluetooth: false
            17500 scan
            17700 volcano connect
            18000 volcano connected
            19000 > disconnect
            19000 choices: 3
            19000 closing: VOLCANO
            19000 active: null
            19000 closing: null
            19000 volcano disconnect
        """)
    }

    @Test
    fun leavesADeviceWithARunningWorkflow() = runTest {
        val t = trace()
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("workflow", 5_000) { startWorkflow(pumping) }
        t.act("disconnect", 5_000) { disconnect() }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            3000 > workflow
            3000 run: step 0
            3000 volcano write Target temp d0 07 00 00
            3020 volcano write Heater ON 00
            3040 run: step 1
            3040 volcano write Pump ON 00
            8000 > disconnect
            8000 choices: 2
            8000 closing: VOLCANO
            8000 active: null
            8000 owed: [Pump of VOLCANO]
            8000 volcano write Pump OFF 00
            8020 owed: [Pump of VOLCANO, Heater of VOLCANO]
            8020 volcano write Heater OFF 00
            8040 run: Cancelled
            8040 owed: [Heater of VOLCANO]
            8040 owed: []
            8040 closing: null
            8040 volcano disconnect
        """)
    }

    @Test
    fun leavesADeviceWithTimersForAnotherOne() = runTest {
        val t = trace(pumpLimitMs = 30_000)
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("heater off later", 5_000) { startThenHeaterOff(short, 5) }
        t.act("pump", 2_000) { setPumpManual(true) }
        // The first "off" is refused: the connection stays open until the second one has worked
        t.volcano.failOffWrites = 1
        t.act("another device", 2_000) { connect(FOUND_VENTY) }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            3000 > heater off later
            3000 run: step 0
            3000 volcano write Target temp d0 07 00 00
            3020 volcano write Heater ON 00
            3040 run: step 1
            6040 run: Finished
            6040 heater off later: true
            8000 > pump
            8000 volcano write Pump ON 00
            8000 pump limit: true
            10000 > another device
            10000 choices: 2
            10000 choices: 3
            10000 closing: VOLCANO
            10000 pump limit: false
            10000 owed: [Pump of VOLCANO]
            10000 heater off later: false
            10000 owed: [Pump of VOLCANO, Heater of VOLCANO]
            10000 active: null
            10000 active: VENTY
            10000 venty connect
            10000 volcano write Pump OFF 00
            10000 volcano write Heater OFF 00
            10020 owed: [Pump of VOLCANO]
            10300 venty connected
            10300 venty write Venty 02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            10300 volcano write Pump OFF 00
            10320 owed: []
            10320 closing: null
            10320 volcano disconnect
            10420 venty write Venty 1d 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            10660 venty write Venty 04 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            10780 venty write Venty 05 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            10900 venty write Venty 06 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
        """)
    }

    @Test
    fun endsEverythingBeforeTheAppEnds() = runTest {
        val t = trace()
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("by hand", 2_000) {
            setHeaterOn(true)
            setPumpManual(true)
        }
        t.act("search", 100) { startScan() }
        t.note("> shutdown")
        launch { t.note("done: ${t.controller.shutdown(heaterOff = true)}") }
        advanceTimeBy(5_000)
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            3000 > by hand
            3000 volcano write Heater ON 00
            3000 volcano write Pump ON 00
            5000 > search
            5000 scanning: true
            5000 scan
            5100 > shutdown
            5100 owed: [Pump of VOLCANO]
            5100 owed: [Pump of VOLCANO, Heater of VOLCANO]
            5100 choices: 2
            5100 closing: VOLCANO
            5100 active: null
            5100 scanning: false
            5100 volcano write Pump OFF 00
            5100 volcano write Heater OFF 00
            5120 owed: [Heater of VOLCANO]
            5120 owed: []
            5120 closing: null
            5120 volcano disconnect
            5120 done: true
        """)
    }

    @Test
    fun theTourTakesOverAndGivesTheDeviceBack() = runTest {
        val t = trace()
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("workflow", 3_000) { startWorkflow(pumping) }
        t.act("tour", 3_000) {
            setTutorialActive(true)
            connectTutorialDevice()
        }
        t.act("workflow on the demo device", 3_000) { startWorkflow(pumping) }
        t.act("search", 1_000) { startScan() }
        t.act("end of the tour", 3_000) { endTutorial(returnTo = FOUND_VOLCANO) }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            3000 > workflow
            3000 run: step 0
            3000 volcano write Target temp d0 07 00 00
            3020 volcano write Heater ON 00
            3040 run: step 1
            3040 volcano write Pump ON 00
            6000 > tour
            6000 tour: true
            6000 choices: 2
            6000 choices: 3
            6000 closing: VOLCANO
            6000 active: null
            6000 active: DEMO:VOLCANO
            6000 owed: [Pump of VOLCANO]
            6000 volcano write Pump OFF 00
            6000 demo connect
            6020 owed: [Pump of VOLCANO, Heater of VOLCANO]
            6020 volcano write Heater OFF 00
            6040 run: Cancelled
            6040 owed: [Heater of VOLCANO]
            6040 owed: []
            6040 closing: null
            6040 volcano disconnect
            6300 demo connected
            9000 > workflow on the demo device
            9000 run: step 0
            9000 demo write Target temp d0 07 00 00
            9020 demo write Heater ON 00
            9040 run: step 1
            9040 demo write Pump ON 00
            12000 > search
            12000 scanning: true
            12000 scan
            12200 found: [VOLCANO -60]
            12200 found: [DEMO:VOLCANO -40, VOLCANO -60]
            12200 found: [DEMO:VOLCANO -40, VOLCANO -50]
            13000 > end of the tour
            13000 owed: [Pump of DEMO:VOLCANO]
            13000 owed: [Pump of DEMO:VOLCANO, Heater of DEMO:VOLCANO]
            13000 choices: 4
            13000 closing: DEMO:VOLCANO
            13000 active: null
            13000 tour: false
            13000 found: [VOLCANO -50]
            13000 choices: 5
            13000 active: VOLCANO
            13000 demo write Pump OFF 00
            13000 scanning: false
            13000 volcano connect
            13020 demo write Heater OFF 00
            13040 run: Cancelled
            13040 owed: [Heater of DEMO:VOLCANO]
            13040 owed: []
            13040 closing: null
            13040 demo disconnect
            13300 volcano connected
        """)
    }

    @Test
    fun aWishThatWaitsForTheConnectionEndsWithStop() = runTest {
        val t = trace()
        t.act("connect and heat", 5_000) { connectAndHeat(FOUND_VOLCANO) }
        t.act("connect and start", 1_000) { connectAndStart(FOUND_VENTY, short) }
        t.act("stop", 5_000) { runVoice("stopp", emptyList(), TempUnit.Celsius) }
        t.act("connect and heat", 100) { connectAndHeat(FOUND_VOLCANO) }
        t.act("disconnect", 5_000) { disconnect() }
        t.act("connect", 5_000) { connect(FOUND_VOLCANO) }
        t.assertWay("""
            0 > connect and heat
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            1800 volcano write Heater ON 00
            5000 > connect and start
            5000 choices: 2
            5000 choices: 3
            5000 closing: VOLCANO
            5000 active: null
            5000 active: VENTY
            5000 venty connect
            5000 closing: null
            5000 volcano disconnect
            5300 venty connected
            5300 venty write Venty 02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            5420 venty write Venty 1d 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            5660 venty write Venty 04 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            5780 venty write Venty 05 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            5900 venty write Venty 06 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
            6000 > stop
            6000 message: VoiceHeard(heard=stopp, understood=true)
            11000 > connect and heat
            11000 choices: 4
            11000 choices: 5
            11000 closing: VENTY
            11000 active: null
            11000 active: VOLCANO
            11000 volcano connect
            11000 closing: null
            11000 venty disconnect
            11100 > disconnect
            11100 choices: 6
            11100 closing: VOLCANO
            11100 active: null
            11100 closing: null
            11100 volcano disconnect
            16100 > connect
            16100 choices: 7
            16100 active: VOLCANO
            16100 volcano connect
            16400 volcano connected
        """)
    }

    /** The balloon limit and the recording end by themselves, each at its own time. */
    @Test
    fun aRecordingEndsWithTheHeater() = runTest {
        val t = trace(pumpLimitMs = 2_000)
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("record", 100) { startRecording() }
        t.act("heater on", 5_000) { toggleHeater() }
        t.act("pump on", 5_000) { togglePump() }
        t.act("heater off", 5_000) { toggleHeater() }
        t.act("taken over", 100) { consumeAutoRecorded() }
        t.assertWay("""
            0 > connect
            0 choices: 1
            0 active: VOLCANO
            0 volcano connect
            300 volcano connected
            3000 > record
            3100 > heater on
            3100 volcano write Heater ON 00
            8100 > pump on
            8100 volcano write Pump ON 00
            8100 pump limit: true
            10100 owed: [Pump of VOLCANO]
            10100 volcano write Pump OFF 00
            10120 pump limit: false
            10120 owed: []
            10120 message: PumpAutoStopped
            13100 > heater off
            13100 owed: [Heater of VOLCANO]
            13100 volcano write Heater OFF 00
            13120 owed: []
            13120 recorded: [SetTarget(celsius=185.0, waitUntilReached=false), Wait(seconds=5), Pump(seconds=2, during=[])]
            18100 > taken over
            18100 recorded: null
        """)
    }

    /** What the app does, what goes over the air and what the device reports, one after the other. */
    @Test
    fun theRunLogTellsWhatHappened() = runTest {
        val t = trace()
        t.act("connect", 3_000) { connect(FOUND_VOLCANO) }
        t.act("target", 1_000) { setTarget(195.0) }
        t.act("heater on", 1_000) { setHeaterOn(true) }
        t.volcano.failOffWrites = 1
        t.act("heater off", 5_000) { setHeaterOn(false) }
        t.act("disconnect", 1_000) { disconnect() }
        assertEquals("""
            Error Notify Auto-off remaining: Characteristic 1011000c-5354-4f52-5a26-4249434b454c fehlt
            DeviceTarget 185.0
            Connected
            ManualTarget 195.0
            BleWrite Target temp  9e 07 00 00  = 195.0 °C
            DeviceTarget 195.0
            ManualHeater 1
            BleWrite Heater ON  00
            DeviceHeater 1
            ManualHeater 0
            BleWrite Heater OFF  00
            Error Write Heater OFF: busy
            Error Heater off: busy
            BleWrite Heater OFF  00
            DeviceHeater 0
            Disconnected
        """.trimIndent(), t.runLog())
    }

    @Test
    fun theSearchKeepsWhatItFoundAndTellsAFailure() = runTest {
        val t = trace()
        t.act("search", 1_000) { startScan() }
        t.act("search anew", 100) { rescan() }
        t.act("stop", 1_000) { stopScan() }
        t.act("search", 16_000) { startScan() }
        t.scanError = BleException("Bluetooth is off")
        t.act("search", 1_000) { startScan() }
        t.assertWay("""
            0 > search
            0 scanning: true
            0 scan
            200 found: [VOLCANO -60]
            200 found: [DEMO:VOLCANO -40, VOLCANO -60]
            200 found: [DEMO:VOLCANO -40, VOLCANO -50]
            1000 > search anew
            1000 found: []
            1000 scanning: false
            1000 scanning: true
            1000 scan
            1100 > stop
            1100 scanning: false
            2100 > search
            2100 scanning: true
            2100 scan
            2300 found: [VOLCANO -60]
            2300 found: [DEMO:VOLCANO -40, VOLCANO -60]
            2300 found: [DEMO:VOLCANO -40, VOLCANO -50]
            17100 scanning: false
            18100 > search
            18100 scanning: true
            18100 scan
            18100 message: ScanFailed(detail=Bluetooth is off)
            18100 scanning: false
        """)
    }
}
