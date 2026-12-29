package sunny.app.sb.vapo.device

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.protocol.ascii
import sunny.app.sb.vapo.protocol.toHex
import sunny.app.sb.vapo.protocol.u16le
import sunny.app.sb.vapo.protocol.u32leBytes
import sunny.app.sb.vapo.testing.FakeBleConnection

/**
 * Random and cut-off Bluetooth answers (inbox/vapo-app#173): the parsers and the devices must get over every one of them, also
 * over an answer of a firmware nobody has seen yet. The rounds are always the same, and a failure names its bytes.
 */
class RandomAnswersTest {

    /** Up to 24 bytes, more often one of the lengths and commands the devices really send. */
    private fun answer(random: Random): ByteArray {
        val size = if (random.nextBoolean()) random.nextInt(25) else listOf(1, 2, 4, 14, 15, 16, 17, 20).random(random)
        val bytes = random.nextBytes(size)
        if (size > 0 && random.nextInt(4) > 0)
            bytes[0] = COMMANDS.random(random).toByte()
        // Values at the edges
        repeat(random.nextInt(3)) { if (size > 1) bytes[random.nextInt(1, size)] = listOf(0, 1, 0x7F, -0x80, -1).random(random).toByte() }
        return bytes
    }

    @Suppress("TooGenericExceptionCaught") // whatever it is: the message has to name the bytes
    private inline fun check(round: Int, answers: List<ByteArray>, block: () -> Unit) = try {
        block()
    } catch (e: Throwable) {
        throw AssertionError("round $round, ${answers.joinToString { "[" + it.toHex() + "]" }}: $e", e)
    }

    @Test
    fun theParsersReadOrRefuseEveryAnswer() {
        val random = Random(173)
        for (round in 1..PARSED)
        {
            val bytes = answer(random)
            check(round, listOf(bytes)) {
                VolcanoProtocol.decodeTemp(bytes)?.let { assertTrue(it in PLAUSIBLE, "$it") }
                VolcanoProtocol.decodeU16(bytes)?.let { assertTrue(it in 0..0xFFFF) }
                VolcanoProtocol.decodeNumber(bytes)?.let { assertTrue(it in 0..0xFFFFFFFFL) }
                VolcanoProtocol.decodeRegister(bytes)
                assertPrintable(bytes.ascii())
                VentyProtocol.parseStatus(bytes)?.let { status ->
                    status.currentTemp?.let { assertTrue(it in PLAUSIBLE, "$it") }
                    assertTrue(status.targetTemp >= 0 && status.boostOffset >= 0 && status.superBoostOffset >= 0, "$status")
                    assertTrue(status.batteryPercent >= 0 && status.autoOffSeconds in 0..510, "$status")
                }
                VentyProtocol.parseFirmware(bytes)?.let { assertPrintable(it.firmware + it.bootloader) }
                VentyProtocol.parseSerial(bytes)?.let(::assertPrintable)
                VentyProtocol.parseExtended(bytes)?.let { assertTrue(it.heaterMinutes in 0..0xFFFFFF && it.chargingMinutes in 0..0xFFFFFF, "$it") }
                VentyProtocol.parseBrightnessVibration(bytes)
            }
        }
    }

    private fun assertPrintable(text: String) = assertTrue(text.all { it in ' '..'~' }, text)

    @Test
    fun theVolcanoGoesOnAfterEveryAnswer() = runTest {
        val random = Random(174)
        for (round in 1..CONNECTIONS)
        {
            val values = VOLCANO_VALUES.associateWith { answer(random) }
            check(round, values.values.toList()) {
                val connection = FakeBleConnection(values)
                val volcano = VolcanoDevice("a", "Volcano", connection, backgroundScope) { LIMIT }
                volcano.connect()
                hearsStill(connection, List(ANSWERS) { VOLCANO_VALUES.random(random) to answer(random) }) { target ->
                    connection.notify(VolcanoProtocol.TARGET_TEMP, u32leBytes(target * 10L))
                    runCurrent()
                    assertEquals(target.toDouble(), volcano.state.value.targetTemp)
                    // Whatever the device said before
                    volcano.setTargetTemp(230.0)
                    assertEquals(LIMIT, VolcanoProtocol.decodeTemp(connection.writes.last().second))
                }
                volcano.disconnect()
            }
        }
    }

    @Test
    fun theVentyGoesOnAfterEveryAnswer() = runTest {
        val random = Random(175)
        for (round in 1..CONNECTIONS)
        {
            val connection = FakeBleConnection()
            val venty = VentyDevice("a", "Venty", connection, CoroutineScope(backgroundScope.coroutineContext)) { LIMIT }
            venty.connect()
            hearsStill(connection, List(ANSWERS) { VentyProtocol.CONTROL to answer(random) }, round) { target ->
                // With any offsets the device may have reported: target and offset together stay at the limit
                venty.setTargetTemp(230.0)
                val state = venty.state.value
                val sent = connection.writes.last { it.second.u8At(1) == VentyProtocol.Mask.TARGET }.second.u16le(4) / 10.0
                assertTrue(sent == VentyProtocol.MIN_TEMP || sent + state.offsetOf(state.heatMode) <= LIMIT, "$sent sent in $state")

                val battery = target - 100
                connection.notify(VentyProtocol.CONTROL, ByteArray(16).also { it[0] = VentyProtocol.CMD_STATUS.toByte(); it[8] = battery.toByte() })
                runCurrent()
                assertEquals(battery, venty.state.value.batteryPercent)
            }
            venty.disconnect()
        }
    }

    private fun ByteArray.u8At(i: Int) = this[i].toInt() and 0xFF

    /** Lets the device report each of [answers] and checks with [works] that it still listens: an error would have ended that without a word. */
    private suspend fun TestScope.hearsStill(
        connection: FakeBleConnection, answers: List<Pair<String, ByteArray>>, round: Int = 0, works: suspend (target: Int) -> Unit,
    ) {
        answers.forEachIndexed { i, (characteristic, bytes) ->
            check(round, listOf(bytes)) {
                connection.notify(characteristic, bytes)
                runCurrent()
                works(100 + i)
            }
        }
    }

    private companion object {
        const val PARSED = 50_000
        const val CONNECTIONS = 40
        const val ANSWERS = 50
        const val LIMIT = 185.0

        /** Start-up noise above it is no temperature. */
        val PLAUSIBLE = 0.0..300.0

        val COMMANDS = listOf(
            VentyProtocol.CMD_STATUS, VentyProtocol.CMD_STATUS, VentyProtocol.CMD_FIRMWARE, VentyProtocol.CMD_EXTENDED,
            VentyProtocol.CMD_DEVICE_DATA, VentyProtocol.CMD_BRIGHTNESS_VIBRATION, VentyProtocol.CMD_ADVERTISING_INFO,
        )

        val VOLCANO_VALUES = listOf(
            VolcanoProtocol.CURRENT_TEMP, VolcanoProtocol.TARGET_TEMP, VolcanoProtocol.REGISTER1, VolcanoProtocol.REGISTER2,
            VolcanoProtocol.REGISTER3, VolcanoProtocol.AUTO_OFF_REMAINING, VolcanoProtocol.AUTO_OFF_TIME, VolcanoProtocol.BRIGHTNESS,
            VolcanoProtocol.SERIAL, VolcanoProtocol.FIRMWARE, VolcanoProtocol.FIRMWARE_BLE, VolcanoProtocol.HEATING_HOURS, VolcanoProtocol.HEATING_MINUTES,
        )
    }
}
