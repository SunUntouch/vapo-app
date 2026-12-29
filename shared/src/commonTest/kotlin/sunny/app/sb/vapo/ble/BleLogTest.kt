package sunny.app.sb.vapo.ble

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.testing.hex

class BleLogTest {

    @Test
    fun detectsRepeatsAndPolls() {
        val log = BleLog()
        log.add(LogDirection.Write, VentyProtocol.CONTROL, VentyProtocol.request(VentyProtocol.CMD_STATUS))
        log.add(LogDirection.Notify, VentyProtocol.CONTROL, hex("01 00 00 80"))
        log.add(LogDirection.Notify, VentyProtocol.CONTROL, hex("01 00 00 80"))
        log.add(LogDirection.Notify, VentyProtocol.CONTROL, hex("01 00 01 80"))

        val e = log.entries.value
        assertTrue(e[0].isVentyPoll)
        assertFalse(e[1].isRepeat)
        assertTrue(e[2].isRepeat)
        assertFalse(e[3].isRepeat)
        assertFalse(e[1].isVentyPoll)
    }

    @Test
    fun capacityIsLimited() {
        val log = BleLog(capacity = 3)
        repeat(5) { log.info("e$it") }
        assertEquals(listOf("e2", "e3", "e4"), log.entries.value.map { it.text })
        log.clear()
        assertTrue(log.entries.value.isEmpty())
    }

    @Test
    fun formatUsesReadableNames() {
        val log = BleLog()
        log.add(LogDirection.Write, VolcanoProtocol.TARGET_TEMP, hex("3a 07 00 00"))
        val line = log.entries.value.single().format()
        assertTrue("→" in line && "Target temp" in line && "3a 07 00 00" in line, line)
    }

    @Test
    fun loggingConnectionRecordsTraffic() = runTest {
        val fake = FakeBleConnection(mapOf(VolcanoProtocol.CURRENT_TEMP to hex("da 02 00 00")))
        val log = BleLog()
        val conn = LoggingBleConnection(fake, log, "Test")

        conn.connect()
        conn.read(VolcanoProtocol.CURRENT_TEMP)
        conn.write(VolcanoProtocol.HEATER_ON, byteArrayOf(0))
        val received = launch { conn.notifications.first() }
        runCurrent()
        fake.notify(VolcanoProtocol.CURRENT_TEMP, hex("db 02 00 00"))
        received.join()

        val dirs = log.entries.value.map { it.direction }
        assertTrue(LogDirection.Read in dirs)
        assertTrue(LogDirection.Write in dirs)
        assertTrue(LogDirection.Notify in dirs)
        assertEquals(ConnectionState.Connected, conn.state.value)
    }
}
