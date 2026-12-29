package sunny.app.sb.vapo.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.protocol.toHex
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.testing.hex

/** Device implementations against a simulated BLE connection, with real captures. */
class DeviceTest {

    @Test
    fun modelDetectionFromAdvertisedName() {
        assertEquals(DeviceModel.VolcanoHybrid, DeviceModel.fromAdvertisedName("S&B VOLCANO H"))
        assertEquals(DeviceModel.Venty, DeviceModel.fromAdvertisedName("S&B VY___2CD"))
        assertEquals(DeviceModel.Venty, DeviceModel.fromAdvertisedName("s&b vy1ab2cd"))
        assertEquals(DeviceModel.Unknown, DeviceModel.fromAdvertisedName("[LG] webOS TV"))
        assertEquals(DeviceModel.Unknown, DeviceModel.fromAdvertisedName(null))
    }

    private fun volcanoConnection() = FakeBleConnection(
        mapOf(
            VolcanoProtocol.CURRENT_TEMP to hex("da 02 00 00"), // 73.0 °C
            VolcanoProtocol.TARGET_TEMP to hex("08 07 00 00"),  // 180.0 °C
            VolcanoProtocol.REGISTER1 to hex("00 00 00 00"),
            VolcanoProtocol.REGISTER2 to hex("00 20 00 00"),
            VolcanoProtocol.SERIAL to "VH1A234V00".encodeToByteArray(),
            VolcanoProtocol.FIRMWARE to "V01.03.00.00".encodeToByteArray(),
            VolcanoProtocol.HEATING_HOURS to hex("71 00 00 00"),
            VolcanoProtocol.HEATING_MINUTES to hex("33 00"),
            VolcanoProtocol.AUTO_OFF_TIME to hex("08 07"),
        )
    )

    @Test
    fun volcanoReadsInitialStateAndInfo() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()

        assertEquals(73.0, v.state.value.currentTemp)
        assertEquals(180.0, v.state.value.targetTemp)
        assertFalse(v.state.value.heaterOn)
        assertFalse(v.state.value.fahrenheit)
        assertEquals("VH1A234V00", v.info.value.serial)
        assertEquals("V01.03.00.00", v.info.value.firmware)
        assertTrue(v.info.value.details.contains(InfoKey.OperatingTime to InfoValue.Minutes(113 * 60 + 51)))
        assertTrue(VolcanoProtocol.CURRENT_TEMP in conn.notifyEnabled)
        assertTrue(VolcanoProtocol.REGISTER1 in conn.notifyEnabled)
    }

    /** Every new connection counts, a connect on a standing one does not (inbox/vapo-app#92). */
    @Test
    fun connectionCountGrowsWithEveryNewConnection() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        assertEquals(0, v.connectionCount.value)
        v.connect()
        assertEquals(1, v.connectionCount.value)
        v.connect()
        assertEquals(1, v.connectionCount.value)
        // Dropped by the device, connected again by the reconnect loop
        conn.stateFlow.value = ConnectionState.Disconnected
        v.connect()
        assertEquals(2, v.connectionCount.value)
    }

    /** The Volcano's 1-s "vibration" is a pump burst (0x2000 alone): it must not count as pumping. */
    @Test
    fun volcanoVibrationBurstIsNotPumping() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        conn.notify(VolcanoProtocol.REGISTER1, hex("23 26 00 00")) // heater on + vibration burst
        runCurrent()
        assertTrue(v.state.value.heaterOn)
        assertFalse(v.state.value.pumpOn)
    }

    /**
     * Real capture of 25.12.2026 (inbox/vapo-app#163): "off", then "on" again, and the answer to the question
     * "really off?" arrived 1 ms after the report that the pump runs. The report counts, not the older answer.
     */
    @Test
    fun volcanoReportBeatsAnAnswerThatWasOnItsWay() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        runCurrent()
        conn.duringRead = {
            conn.notify(VolcanoProtocol.REGISTER1, hex("00 30 00 00"))
            delay(1)
        }
        assertTrue(v.refreshSwitches())
        assertTrue(v.state.value.pumpOn, "the pump runs, the late answer must not hide it")

        // Without a report in between the answer counts, also right after such a case
        conn.duringRead = {}
        assertTrue(v.refreshSwitches())
        assertFalse(v.state.value.pumpOn)
    }

    /** The later check of a workflow target reads the Volcano's target again into the state. */
    @Test
    fun volcanoRefreshesTheTarget() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        conn.values[VolcanoProtocol.TARGET_TEMP] = hex("02 08 00 00") // 205.0 °C
        v.setTargetTemp(205.0)
        assertEquals(205.0, v.state.value.targetTemp)

        conn.values[VolcanoProtocol.TARGET_TEMP] = hex("08 07 00 00") // silently back at 180.0 °C
        assertTrue(v.refreshTargetTemp())
        assertEquals(180.0, v.state.value.targetTemp)
        assertTrue(v.targetConfirmMs < 1_000, "the Volcano knows the target right after the write")
    }

    /**
     * The device does not necessarily notify the client about its own writes: the state must still
     * follow the command, via the read-back after the write (regression: "tapping 180 does nothing").
     */
    @Test
    fun volcanoReadsBackAfterWritesWithoutNotification() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()

        conn.values[VolcanoProtocol.TARGET_TEMP] = hex("94 07 00 00") // device accepted 194.0 °C
        v.setTargetTemp(194.0)
        assertEquals(194.0, v.state.value.targetTemp)

        // Register 1 is notified by the device; a read right after the trigger write would return
        // the stale value (seen on the real device), so the state must only follow the notification.
        conn.values[VolcanoProtocol.REGISTER1] = hex("00 00 00 00") // stale
        v.setHeater(true)
        assertEquals(VolcanoProtocol.HEATER_ON, conn.writes.last().first)
        conn.notify(VolcanoProtocol.REGISTER1, hex("23 00 00 00")) // real capture: heater on
        runCurrent()
        assertTrue(v.state.value.heaterOn)
        v.setPump(true)
        conn.notify(VolcanoProtocol.REGISTER1, hex("23 36 00 00")) // real capture: heater + pump
        runCurrent()
        assertTrue(v.state.value.pumpOn)
        assertTrue(v.state.value.heaterOn)
    }

    @Test
    fun volcanoNotificationsUpdateState() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()

        conn.notify(VolcanoProtocol.REGISTER1, hex("23 36 00 00")) // real capture: heater + pump
        conn.notify(VolcanoProtocol.CURRENT_TEMP, hex("ff 06 00 00")) // 179.1 °C
        runCurrent()

        val s = v.state.value
        assertTrue(s.heaterOn)
        assertTrue(s.pumpOn)
        assertEquals(179.1, s.currentTemp)
        assertTrue(s.setpointReached) // ≤ 1 °C below target
    }

    /** Lowering the target of a hot Volcano: not ready until it has cooled down to it (issue #42). */
    @Test
    fun volcanoIsNotReadyWhileCoolingToALowerTarget() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        conn.notify(VolcanoProtocol.REGISTER1, hex("23 00 00 00")) // heater on, target 180 °C
        conn.notify(VolcanoProtocol.CURRENT_TEMP, temp(200.0))
        runCurrent()
        assertFalse(v.state.value.setpointReached) // connected while still too hot

        conn.notify(VolcanoProtocol.CURRENT_TEMP, temp(182.1))
        runCurrent()
        assertFalse(v.state.value.setpointReached)

        conn.notify(VolcanoProtocol.CURRENT_TEMP, temp(182.0))
        runCurrent()
        assertTrue(v.state.value.setpointReached)
    }

    /** Once reached, an overshoot keeps "ready"; a new target or too cold starts over. */
    @Test
    fun volcanoStaysReadyThroughAnOvershoot() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        conn.notify(VolcanoProtocol.REGISTER1, hex("23 00 00 00")) // heater on, target 180 °C

        /** Feeds a current temperature and returns whether the target counts as reached. */
        suspend fun reachedAt(celsius: Double): Boolean {
            conn.notify(VolcanoProtocol.CURRENT_TEMP, temp(celsius))
            runCurrent()
            return v.state.value.setpointReached
        }

        assertFalse(reachedAt(178.9))
        assertTrue(reachedAt(179.0))
        assertTrue(reachedAt(184.0)) // overshoot
        assertFalse(reachedAt(178.0)) // dropped below: gone
        assertFalse(reachedAt(184.0)) // coming from above again needs the narrow band
        assertTrue(reachedAt(180.0))

        conn.notify(VolcanoProtocol.TARGET_TEMP, temp(170.0))
        runCurrent()
        assertFalse(v.state.value.setpointReached) // new target, still at 180 °C

        assertTrue(reachedAt(171.0))
        conn.notify(VolcanoProtocol.REGISTER1, hex("00 00 00 00")) // heater off
        runCurrent()
        assertFalse(v.state.value.setpointReached)
    }

    /** A temperature as the Volcano sends it (tenths of °C). */
    private fun temp(celsius: Double) = VolcanoProtocol.encodeTemp(celsius)

    @Test
    fun volcanoCommandsWriteExpectedBytes() = runTest {
        val conn = volcanoConnection()
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        conn.writes.clear()

        v.setTargetTemp(185.0)
        v.setHeater(true)
        v.setPump(false)

        assertEquals(VolcanoProtocol.TARGET_TEMP, conn.writes[0].first)
        assertEquals("3a 07 00 00", conn.writes[0].second.toHex())
        assertEquals(VolcanoProtocol.HEATER_ON, conn.writes[1].first)
        assertEquals(VolcanoProtocol.PUMP_OFF, conn.writes[2].first)
    }

    @Test
    fun ventyInitPollingAndStatus() = runTest {
        val conn = FakeBleConnection()
        val v = VentyDevice("addr", "S&B VY1AB2CD", conn, backgroundScope)
        v.connect()

        assertEquals(listOf(VentyProtocol.CONTROL), conn.notifyEnabled)
        val initCmds = conn.writes.map { it.second[0].toInt() and 0xFF }
        assertEquals(listOf(0x02, 0x1D, 0x01, 0x04, 0x05, 0x06), initCmds)

        // Polling: one STATUS request every 500 ms
        conn.writes.clear()
        advanceTimeBy(1_600)
        assertEquals(3, conn.writes.count { it.second[0].toInt() == VentyProtocol.CMD_STATUS })

        conn.notify(VentyProtocol.CONTROL, hex("01 00 00 80 6c 07 0f 0f 4d 00 00 00 00 00 fa 00"))
        conn.notify(VentyProtocol.CONTROL, hex("02 01 56 30 31 2e 31 31 00 00 00 42 30 31 2e 31 31 00 00 00"))
        conn.notify(VentyProtocol.CONTROL, hex("05 00 00 00 00 00 00 00 00 31 41 42 32 43 44 56 59 0f ff"))
        runCurrent()

        val s = v.state.value
        assertNull(s.currentTemp)
        assertEquals(190.0, s.targetTemp)
        assertEquals(77, s.batteryPercent)
        assertEquals(HeatMode.Off, s.heatMode)
        assertFalse(s.setpointReached) // flag set, but heater off → ignored
        assertEquals("V01.11", v.info.value.firmware)
        assertEquals("VY1AB2CD", v.info.value.serial)
    }

    @Test
    fun ventyPollingStopsAfterDisconnect() = runTest {
        val conn = FakeBleConnection()
        val v = VentyDevice("addr", "S&B VY1AB2CD", conn, backgroundScope)
        v.connect()
        conn.stateFlow.value = ConnectionState.Disconnected
        runCurrent()
        conn.writes.clear()
        advanceTimeBy(3_000)
        assertTrue(conn.writes.isEmpty())
    }

    @Test
    fun ventyHeatModeFrames() = runTest {
        val conn = FakeBleConnection()
        val v = VentyDevice("addr", "S&B VY1AB2CD", conn, backgroundScope)
        v.connect()
        conn.writes.clear()

        v.setHeatMode(HeatMode.SuperBoost)
        v.setHeater(false)
        // setHeatMode waits for the device's confirmation (inbox/vapo-app#97); this fake never
        // confirms, so STATUS polls land in between: look at the mode writes only
        val modeWrites = conn.writes.map { it.second }.filter { it.size > 11 && it[1].toInt() and VentyProtocol.Mask.HEATER != 0 }
        assertEquals(2, modeWrites.size)
        assertEquals(3, modeWrites[0][11].toInt())
        assertEquals(0, modeWrites[1][11].toInt())
        assertEquals(VentyProtocol.Mask.HEATER, modeWrites[1][1].toInt())
    }

    /**
     * Replay of the STATUS answers the real Venty sent on 19.12.2026 (inbox/vapo-app#97): base target
     * 180 °C, boost +12, superboost +5, heater on, then superboost, boost (via normal) and normal (via
     * superboost) from the app. The device reports the effective target (192 in boost, 197 in
     * superboost), and the answer right after a mode write still carries the value of the mode
     * before. The app's target must stay the base target 180 °C on every single answer.
     */
    @Test
    fun ventyKeepsTheBaseTargetThroughTheRealDevicesAnswers() = runTest {
        val conn = FakeBleConnection()
        val v = VentyDevice("addr", "S&B VY1AB2CD", conn, backgroundScope)
        v.connect()
        val answers = listOf(
            "01 00 00 80 08 07 0c 05 2c 00 00 00 00 00 ea 00", // off, 180
            "01 00 00 80 08 07 0c 05 2c 00 00 01 00 00 ea 00", // heater on: normal, 180
            "01 00 00 80 08 07 0c 05 2c 77 00 01 00 00 e8 00",
            "01 00 00 80 08 07 0c 05 2c 77 00 03 00 00 f8 00", // superboost, still 180 (stale)
            "01 00 00 80 b2 07 0c 05 2c 77 00 03 00 00 f8 00", // superboost, 197 = 180 + 12 + 5
            "01 00 00 80 b2 07 0c 05 2c 77 00 01 00 00 f8 00", // step to normal, still 197 (stale)
            "01 00 00 80 08 07 0c 05 2c 77 00 02 00 00 f8 00", // boost, still 180 (stale)
            "01 00 00 80 80 07 0c 05 2c 77 00 02 00 00 f8 00", // boost, 192 = 180 + 12
            "01 00 00 80 80 07 0c 05 2b 77 00 03 00 00 f8 00", // step to superboost, still 192 (stale)
            "01 00 00 80 b2 07 0c 05 2b 77 00 01 00 00 f8 00", // normal, still 197 (stale)
            "01 00 00 80 08 07 0c 05 2b 77 00 01 00 00 f8 00", // normal, 180
        )
        for (a in answers) {
            conn.notify(VentyProtocol.CONTROL, hex(a))
            runCurrent()
            assertEquals(180.0, v.state.value.targetTemp, a)
        }
        assertEquals(HeatMode.Normal, v.state.value.heatMode)
    }

    /** The first answer after connecting is taken as it is: base = reported minus the mode's offsets. */
    @Test
    fun ventyFirstAnswerInBoostGivesTheBaseTarget() = runTest {
        val conn = FakeBleConnection()
        val v = VentyDevice("addr", "S&B VY1AB2CD", conn, backgroundScope)
        v.connect()
        // superboost, 197 °C reported, offsets 12 + 5
        conn.notify(VentyProtocol.CONTROL, hex("01 00 00 80 b2 07 0c 05 2c 77 00 03 00 00 f8 00"))
        runCurrent()
        assertEquals(180.0, v.state.value.targetTemp)
    }

    /**
     * Writing the mode the Venty is already in moves it on like its button (boost → superboost,
     * superboost → normal; measured 19.12.2026), so the plan for the same mode is empty. Off is
     * always sent.
     */
    @Test
    fun ventyNeverWritesTheModeItIsIn() {
        for (m in listOf(HeatMode.Normal, HeatMode.Boost, HeatMode.SuperBoost))
            assertEquals(emptyList(), VentyDevice.heatModePlan(m, m), "$m")
        assertEquals(listOf(HeatMode.Off), VentyDevice.heatModePlan(HeatMode.Off, HeatMode.Off))
    }
}
