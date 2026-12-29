package sunny.app.sb.vapo.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.protocol.toHex
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.testing.hex

/** Device settings (auto-off, brightness, vibration, °F, display): byte formats and round trips. */
class DeviceSettingsTest {

    @Test
    fun volcanoWriteFormats() {
        // Register write rule: lower 16 bits = bit, +0x10000 = set
        assertEquals("00 02 01 00", VolcanoProtocol.registerWrite(VolcanoProtocol.Reg2.FAHRENHEIT, set = true).toHex())
        assertEquals("00 02 00 00", VolcanoProtocol.registerWrite(VolcanoProtocol.Reg2.FAHRENHEIT, set = false).toHex())
        assertEquals("00 04 01 00", VolcanoProtocol.registerWrite(VolcanoProtocol.Reg3.VIBRATION_OFF, set = true).toHex())
        assertEquals("08 07", VolcanoProtocol.encodeU16(1800).toHex()) // 30 min auto-off, like the real read value
    }

    @Test
    fun ventyWriteFormats() {
        val b = VentyProtocol.setBrightness(5)
        assertEquals(listOf(0x06, 0x01, 5), listOf(b[0].toInt(), b[1].toInt(), b[2].toInt()))
        val v = VentyProtocol.setVibration(false)
        assertEquals(listOf(0x06, 0x08, 0), listOf(v[0].toInt(), v[1].toInt(), v[5].toInt()))
        val f = VentyProtocol.setFahrenheit(true)
        assertEquals(listOf(0x01, 0x80, 0x01, 0x01), listOf(f[0].toInt(), f[1].toInt() and 0xFF, f[14].toInt(), f[15].toInt()))
        assertEquals(9, VentyProtocol.setBrightness(42)[2].toInt()) // clamped to 1..9
    }

    @Test
    fun ventyAutoOffCounterAndReset() {
        // Real capture while heating: byte 9 = 0x77 (119 s), byte 10 = 0 → the two bytes are added
        val status = hex("01 00 00 80 08 07 0f 0f 4a 77 00 01 00 00 f8 00")
        assertEquals(119, VentyProtocol.parseStatus(status)!!.autoOffSeconds)
        val reset = VentyProtocol.setAutoOffTimer(119)
        assertEquals(listOf(0x01, 0x10, 119, 0), listOf(reset[0].toInt(), reset[1].toInt(), reset[9].toInt(), reset[10].toInt()))
        val long = VentyProtocol.setAutoOffTimer(400) // 255 + 145
        assertEquals(listOf(255, 145), listOf(long[9].toInt() and 0xFF, long[10].toInt() and 0xFF))
    }

    @Test
    fun volcanoReadsSettingsAndWritesInvertedBits() = runTest {
        val conn = FakeBleConnection(
            mapOf(
                VolcanoProtocol.CURRENT_TEMP to hex("da 02 00 00"),
                VolcanoProtocol.TARGET_TEMP to hex("08 07 00 00"),
                VolcanoProtocol.REGISTER1 to hex("00 00 00 00"),
                VolcanoProtocol.REGISTER2 to hex("00 20 00 00"), // real capture: no °F, display on
                VolcanoProtocol.REGISTER3 to hex("67 00 00 00"), // real capture: 0x0400 clear → vibration on
                VolcanoProtocol.AUTO_OFF_TIME to hex("08 07"),
                VolcanoProtocol.BRIGHTNESS to hex("64 00"),
            )
        )
        val v = VolcanoDevice("addr", "S&B VOLCANO H", conn, backgroundScope)
        v.connect()
        val s = v.settings.value
        assertEquals(30, s.autoOffMinutes)
        assertEquals(100, s.brightness)
        assertEquals(true, s.vibration)
        assertEquals(false, s.fahrenheit)
        assertEquals(true, s.displayOnCooling)

        v.setVibration(false)
        assertEquals(VolcanoProtocol.REGISTER3 to "00 04 01 00", conn.writes.last().let { it.first to it.second.toHex() })
        v.setDisplayOnCooling(false)
        assertEquals("00 10 01 00", conn.writes.last().second.toHex())
        v.setAutoOffMinutes(60)
        assertEquals("10 0e", conn.writes.last().second.toHex()) // 3600 s
    }

    /** End to end against the simulators: the value shown must be what the device applied. */
    @Test
    fun settingsRoundTripOnDemoDevices() = runTest {
        val noHardware = object : BlePlatform {
            override val scanner = object : BleScanner { override fun scan() = flow<sunny.app.sb.vapo.ble.BleAdvertisement> { awaitCancellation() } }
            override fun connectionTo(address: String): BleConnection = error("no hardware")
        }
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }

        val volcano = VolcanoDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, platform.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS), backgroundScope)
        volcano.connect()
        volcano.setAutoOffMinutes(45)
        volcano.setBrightness(30)
        volcano.setFahrenheit(true)
        volcano.setVibration(false)
        volcano.setTargetTemp(190.0) // not notified by the device → read back
        with(volcano.settings.value) {
            assertEquals(45, autoOffMinutes)
            assertEquals(30, brightness)
            assertEquals(true, fahrenheit)
            assertEquals(false, vibration)
        }
        assertEquals(190.0, volcano.state.value.targetTemp)
        assertTrue(volcano.state.value.fahrenheit)
        volcano.disconnect()

        val venty = VentyDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, platform.connectionTo(DemoBlePlatform.VENTY_ADDRESS), backgroundScope)
        venty.connect()
        advanceTimeBy(1_000)
        assertEquals(7, venty.settings.value.brightness)
        venty.setBrightness(3)
        venty.setVibration(false)
        venty.setFahrenheit(true)
        advanceTimeBy(1_000)
        with(venty.settings.value) {
            assertEquals(3, brightness)
            assertEquals(1..9, brightnessRange)
            assertFalse(vibration!!)
            assertEquals(true, fahrenheit)
        }
        venty.disconnect()
    }
}
