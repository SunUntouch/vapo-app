package sunny.app.sb.vapo.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Encoders and short-answer edge cases of both protocols that the capture-based [ProtocolTest]
 * does not reach. Every write frame is checked for its clamping, since out-of-range values must
 * never reach a heater.
 */
class ProtocolEncodingTest {

    private fun bytes(vararg v: Int) = v.map { it.toByte() }.toByteArray()

    // ---------------------------------------------------------------- Volcano

    @Test
    fun volcanoTempDecodesTwoByteAnswers() {
        assertEquals(185.5, VolcanoProtocol.decodeTemp(bytes(0x3F, 0x07)))
        assertNull(VolcanoProtocol.decodeTemp(bytes(0x3F)))
        // 300.0 °C is the last plausible value, above it is start-up noise
        assertEquals(300.0, VolcanoProtocol.decodeTemp(u32leBytes(3000)))
        assertNull(VolcanoProtocol.decodeTemp(u32leBytes(3001)))
    }

    @Test
    fun volcanoEncodeTempClampsToTheDeviceRange() {
        assertEquals(VolcanoProtocol.MAX_TEMP, VolcanoProtocol.decodeTemp(VolcanoProtocol.encodeTemp(500.0)))
        assertEquals(VolcanoProtocol.MIN_TEMP, VolcanoProtocol.decodeTemp(VolcanoProtocol.encodeTemp(-20.0)))
        assertEquals(185.3, VolcanoProtocol.decodeTemp(VolcanoProtocol.encodeTemp(185.25)))
    }

    @Test
    fun volcanoRegisterDecodesEverySize() {
        assertEquals(0x1234, VolcanoProtocol.decodeRegister(bytes(0x34, 0x12, 0, 0)))
        assertEquals(0x1234, VolcanoProtocol.decodeRegister(bytes(0x34, 0x12)))
        assertEquals(0x34, VolcanoProtocol.decodeRegister(bytes(0x34)))
        assertEquals(0, VolcanoProtocol.decodeRegister(ByteArray(0)))
    }

    @Test
    fun volcanoRegisterWriteSetsOrClearsTheBit() {
        assertContentEquals(bytes(0x00, 0x02, 0x01, 0x00), VolcanoProtocol.registerWrite(0x200, true))
        assertContentEquals(bytes(0x00, 0x02, 0x00, 0x00), VolcanoProtocol.registerWrite(0x200, false))
    }

    @Test
    fun volcanoSmallNumbers() {
        assertContentEquals(bytes(0x2C, 0x01), VolcanoProtocol.encodeU16(300))
        assertEquals(300, VolcanoProtocol.decodeU16(bytes(0x2C, 0x01)))
        assertNull(VolcanoProtocol.decodeU16(bytes(0x2C)))
        assertEquals(300L, VolcanoProtocol.decodeNumber(bytes(0x2C, 0x01)))
        assertEquals(0x0100012CL, VolcanoProtocol.decodeNumber(bytes(0x2C, 0x01, 0x00, 0x01)))
        assertNull(VolcanoProtocol.decodeNumber(bytes(0x2C)))
    }

    // ---------------------------------------------------------------- Venty

    @Test
    fun ventyTargetIsClampedAndLittleEndian() {
        val f = VentyProtocol.setTargetTemp(190.0)
        assertEquals(20, f.size)
        assertEquals(VentyProtocol.CMD_STATUS, f.u8(0))
        assertEquals(VentyProtocol.Mask.TARGET, f.u8(1))
        assertEquals(1900, f.u16le(4))
        assertEquals((VentyProtocol.MAX_TEMP * 10).toInt(), VentyProtocol.setTargetTemp(400.0).u16le(4))
        assertEquals((VentyProtocol.MIN_TEMP * 10).toInt(), VentyProtocol.setTargetTemp(0.0).u16le(4))
    }

    @Test
    fun ventyBoostOffsetsAreClampedTo1To99() {
        val boost = VentyProtocol.setBoostOffset(150)
        assertEquals(VentyProtocol.Mask.BOOST, boost.u8(1))
        assertEquals(99, boost.u8(6))
        assertEquals(1, VentyProtocol.setBoostOffset(0).u8(6))
        val superBoost = VentyProtocol.setSuperBoostOffset(-5)
        assertEquals(VentyProtocol.Mask.SUPERBOOST, superBoost.u8(1))
        assertEquals(1, superBoost.u8(7))
        assertEquals(99, VentyProtocol.setSuperBoostOffset(100).u8(7))
        assertEquals(15, VentyProtocol.setSuperBoostOffset(15).u8(7))
    }

    @Test
    fun ventyAutoOffTimerIsSplitOverTwoBytes() {
        val f = VentyProtocol.setAutoOffTimer(300)
        assertEquals(VentyProtocol.Mask.AUTO_OFF, f.u8(1))
        assertEquals(255, f.u8(9))
        assertEquals(45, f.u8(10))
        // The device adds both bytes: at most 510 s, at least 1 s
        val max = VentyProtocol.setAutoOffTimer(10_000)
        assertEquals(510, max.u8(9) + max.u8(10))
        val min = VentyProtocol.setAutoOffTimer(0)
        assertEquals(1, min.u8(9))
        assertEquals(0, min.u8(10))
    }

    @Test
    fun ventyHeatModeAndSettingsFrames() {
        val heat = VentyProtocol.setHeatMode(VentyProtocol.HEAT_BOOST)
        assertEquals(VentyProtocol.Mask.HEATER, heat.u8(1))
        assertEquals(VentyProtocol.HEAT_BOOST, heat.u8(11))

        val f = VentyProtocol.setFahrenheit(true)
        assertEquals(VentyProtocol.Mask.SETTINGS, f.u8(1))
        assertEquals(VentyProtocol.Settings.FAHRENHEIT, f.u8(14))
        assertEquals(VentyProtocol.Settings.FAHRENHEIT, f.u8(15))
        assertEquals(0, VentyProtocol.setFahrenheit(false).u8(14))
    }

    @Test
    fun ventyBrightnessVibrationAndFind() {
        val b = VentyProtocol.setBrightness(20)
        assertEquals(VentyProtocol.CMD_BRIGHTNESS_VIBRATION, b.u8(0))
        assertEquals(0x01, b.u8(1))
        assertEquals(9, b.u8(2))
        assertEquals(1, VentyProtocol.setBrightness(0).u8(2))
        assertEquals(1, VentyProtocol.setVibration(true).u8(5))
        assertEquals(0, VentyProtocol.setVibration(false).u8(5))
        assertEquals(0x08, VentyProtocol.setVibration(true).u8(1))
        val find = VentyProtocol.findMyDevice()
        assertEquals(VentyProtocol.CMD_FIND_MY_DEVICE, find.u8(0))
        assertEquals(0x01, find.u8(1))
    }

    @Test
    fun ventyReadRequestChangesNothing() {
        val r = VentyProtocol.request(VentyProtocol.CMD_STATUS)
        assertEquals(VentyProtocol.CMD_STATUS, r.u8(0))
        assertEquals(0, r.u8(1))
        assertEquals(0, (2 until 20).sumOf { r.u8(it) })
    }

    @Test
    fun ventyAnswersOfTheWrongCommandOrTooShortAreRejected() {
        assertNull(VentyProtocol.parseStatus(ByteArray(14).also { it[0] = 1 }))
        assertNull(VentyProtocol.parseStatus(ByteArray(16).also { it[0] = 2 }))
        assertNull(VentyProtocol.parseFirmware(ByteArray(7)))
        assertNull(VentyProtocol.parseSerial(ByteArray(16)))
        assertNull(VentyProtocol.parseExtended(ByteArray(6)))
        assertNull(VentyProtocol.parseBrightnessVibration(ByteArray(6)))
    }

    @Test
    fun ventyStatusTreatsTheNoValueMarkerAsUnknown() {
        val raw = ByteArray(16).also {
            it[0] = VentyProtocol.CMD_STATUS.toByte()
            it[2] = 0x00; it[3] = 0x80.toByte() // 0x8000 = no current temperature
            it[9] = 100; it[10] = 19
        }
        val s = VentyProtocol.parseStatus(raw)!!
        assertNull(s.currentTemp)
        assertEquals(119, s.autoOffSeconds)
    }
}
