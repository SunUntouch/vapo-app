package sunny.app.sb.vapo.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.protocol.VentyProtocol as V

/** Moments in which a mode switch of the Venty has to end (mutation probe, inbox/vapo-app#172). */
class VentySwitchGapsTest {
    /** The switch to boost lowers the target first; "off" while that is being written comes before the boost. */
    @Test
    fun heaterOffWhileTheTargetIsLoweredForABoostWritesNoBoost() = runTest {
        val rig = safetyRig(DeviceModel.Venty) { limitOf(DeviceModel.Venty, 190.0) }
        rig.connect()
        rig.controller.setTarget(190.0)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(5_000)
        rig.controller.setHeatMode(HeatMode.Boost)
        advanceTimeBy(10)
        assertEquals("target 180.0", rig.conn.commands.last())
        rig.controller.setHeaterOn(false)
        advanceTimeBy(10_000)
        assertFalse("mode Boost" in rig.conn.commands, "${rig.conn.commands}")
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    /** Boost to normal goes through superboost. If the link was gone meanwhile, the second step is not written any more, however short that was. */
    @Test
    fun aConnectionLossNobodySawEndsTheSwitchToo() = runTest {
        val link = FakeBleConnection()
        val venty = VentyDevice("V1", "Venty", link, backgroundScope)
        suspend fun report(mode: Int) {
            link.notify(V.CONTROL, ByteArray(16).also { it[0] = V.CMD_STATUS.toByte(); it[4] = 100; it[11] = mode.toByte() })
            runCurrent()
        }
        fun modes() = link.writes.map { it.second }.filter { it.size > 11 && it[1].toInt() and V.Mask.HEATER != 0 }.map { it[11].toInt() }

        venty.connect()
        report(V.HEAT_BOOST)
        backgroundScope.launch { venty.setHeatMode(HeatMode.Normal) }
        runCurrent()
        assertEquals(listOf(V.HEAT_SUPERBOOST), modes())

        link.stateFlow.value = ConnectionState.Disconnected
        venty.connect()
        report(V.HEAT_SUPERBOOST)
        advanceTimeBy(5_000)
        assertEquals(listOf(V.HEAT_SUPERBOOST), modes())
    }
}
