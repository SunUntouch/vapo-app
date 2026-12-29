package sunny.app.sb.vapo.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Test data = real captures of the own devices (see docs/protocol.md). */
class ProtocolTest {

    private fun hex(s: String) = s.split(" ").filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun ventyStatusFromRealDevice() {
        val s = VentyProtocol.parseStatus(hex("01 00 00 80 6c 07 0f 0f 4d 00 00 00 00 00 fa 00"))!!
        assertNull(s.currentTemp)
        assertEquals(190.0, s.targetTemp)
        assertEquals(15, s.boostOffset)
        assertEquals(15, s.superBoostOffset)
        assertEquals(77, s.batteryPercent)
        assertEquals(VentyProtocol.HEAT_OFF, s.heatMode)
        assertEquals(false, s.charging)
        assertEquals(false, s.fahrenheit)
    }

    @Test
    fun ventyFirmwareSerialExtended() {
        val fw = VentyProtocol.parseFirmware(hex("02 01 56 30 31 2e 31 31 00 00 00 42 30 31 2e 31 31 00 00 00"))!!
        assertEquals("V01.11", fw.firmware)
        assertEquals("B01.11", fw.bootloader)

        val serial = VentyProtocol.parseSerial(hex("05 00 00 00 00 00 00 00 00 31 41 42 32 43 44 56 59 0f ff"))
        assertEquals("VY1AB2CD", serial)

        val ext = VentyProtocol.parseExtended(hex("04 6f 0f 00 65 1d 00 00 00 00 00 00 00 00 00 00 00 00 00 00"))!!
        assertEquals(3951, ext.heaterMinutes)
        assertEquals(7525, ext.chargingMinutes)

        val bv = VentyProtocol.parseBrightnessVibration(hex("06 00 08 00 00 01 00"))!!
        assertEquals(8, bv.brightness)
        assertTrue(bv.vibration)
    }

    @Test
    fun ventyTargetFrameMatchesDocumentation() {
        val f = VentyProtocol.setTargetTemp(185.0)
        assertEquals(20, f.size)
        assertEquals("01 02 00 00 3a 07 00", f.copyOfRange(0, 7).toHex())
    }

    @Test
    fun ventyHeatModeFrame() {
        val f = VentyProtocol.setHeatMode(VentyProtocol.HEAT_NORMAL)
        assertEquals(0x01, f[0].toInt())
        assertEquals(0x20, f[1].toInt())
        assertEquals(1, f[11].toInt())
    }

    @Test
    fun volcanoTemperaturesFromRealDevice() {
        assertEquals(43.0, VolcanoProtocol.decodeTemp(hex("ae 01 00 00")))
        assertEquals(230.0, VolcanoProtocol.decodeTemp(hex("fc 08 00 00")))
        assertNull(VolcanoProtocol.decodeTemp(hex("ff ff 00 00")))
        assertEquals("fc 08 00 00", VolcanoProtocol.encodeTemp(230.0).toHex())
        assertEquals("3a 07 00 00", VolcanoProtocol.encodeTemp(185.0).toHex())
    }

    @Test
    fun volcanoRegisterBits() {
        // Real captures (FW V01.03): heater on + pump on, then the 1-s "vibration" pump burst
        val pumping = VolcanoProtocol.decodeRegister(hex("23 36 00 00"))
        assertTrue(pumping and VolcanoProtocol.Reg1.HEATER != 0)
        assertTrue(pumping and VolcanoProtocol.Reg1.PUMP != 0)
        assertTrue(pumping and VolcanoProtocol.Reg1.TARGET_REACHED != 0)
        val vibration = VolcanoProtocol.decodeRegister(hex("23 26 00 00"))
        assertTrue(vibration and VolcanoProtocol.Reg1.PUMP == 0)
        assertTrue(vibration and VolcanoProtocol.Reg1.PUMP_RUNNING != 0)
    }
}
