package sunny.app.sb.vapo.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.testing.FakeVaporizer

/** The list of switch-offs that still have to happen (inbox/vapo-app#134), against a device that loses them. */
class OwedOffTest {

    private class Rig(scope: TestScope) {
        val device = FakeVaporizer()
        val active = MutableStateFlow<Vaporizer?>(device)
        val log = mutableListOf<String>()
        val owed = OwedOff(clock = { scope.testScheduler.currentTime }, log = { log += it })
        val events = mutableListOf<OffEvent>()

        init {
            scope.backgroundScope.launch { owed.events.toList(events) }
            scope.backgroundScope.launch { owed.follow(active) }
            scope.runCurrent()
        }

        val offWrites get() = device.commands.count { it == "pump false" }

        fun drop() {
            device.conn.value = ConnectionState.Disconnected
        }

        fun reconnect() {
            device.connections.value++
            device.conn.value = ConnectionState.Connected
        }
    }

    @Test
    fun aConfirmedSwitchOffIsSentOnceAndForgotten() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Pump)
        assertEquals(OffResult.Off, owed.await(0) ?: owed.await())
        advanceTimeBy(60_000)
        assertEquals(1, rig.offWrites)
        assertTrue(rig.events.isEmpty())
        assertTrue(rig.owed.open.value.isEmpty())
    }

    @Test
    fun aWriteTheDeviceIgnoresIsRepeatedUntilItReportsOff() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.loseOffWrites = 2
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(2_000)
        assertTrue(owed.isOpen)
        assertTrue(rig.device.pumping)
        advanceTimeBy(6_000)
        assertFalse(rig.device.pumping)
        assertFalse(owed.isOpen)
        assertEquals(3, rig.offWrites)
    }

    @Test
    fun aStateThatStillShowsTheOldOffDoesNotCount() = runTest {
        val rig = Rig(this)
        // The pump runs, but its switch-on has not been reported yet, and the "off" gets lost
        rig.device.notifies = false
        rig.device.setPump(true)
        rig.device.loseOffWrites = 1
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Pump)
        assertFalse(rig.device.state.value.pumpOn)
        advanceTimeBy(500)
        assertTrue(owed.isOpen, "off in the state, but that was before the switch-on")
        advanceTimeBy(5_000)
        assertFalse(rig.device.pumping)
        assertFalse(owed.isOpen)
        assertEquals(2, rig.offWrites)
    }

    @Test
    fun aDeviceThatDoesNotAnswerStaysOwed() = runTest {
        val rig = Rig(this)
        rig.device.notifies = false
        rig.device.answers = false
        rig.device.pumping = true
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(OwedOff.REPORT_MS + 100)
        assertTrue(owed.isOpen)
        assertEquals(listOf<OffEvent>(OffEvent.Unconfirmed(SwitchPart.Pump)), rig.events)

        rig.device.answers = true
        advanceTimeBy(4_000)
        assertFalse(owed.isOpen)
        assertEquals(OffEvent.OffLate(SwitchPart.Pump), rig.events.last())
        // Told once each
        assertEquals(2, rig.events.size)
    }

    @Test
    fun afterAReconnectARunningPumpGoesOffAndTheUserHearsIt() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.drop()
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(3_000)
        assertEquals(0, rig.offWrites, "nothing is written without a connection")

        rig.reconnect()
        advanceTimeBy(100)
        assertFalse(rig.device.pumping)
        assertEquals(listOf(OwedOff.LATE_PUMP_OFF), rig.log)
        assertEquals(listOf<OffEvent>(OffEvent.OffLate(SwitchPart.Pump)), rig.events)
    }

    @Test
    fun aPumpThatStoppedByItselfNeedsNoWrite() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.drop()
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        // The device stopped on its own; the app still shows the old "on"
        rig.device.pumping = false
        rig.reconnect()
        advanceTimeBy(100)
        assertEquals(0, rig.offWrites)
        assertTrue(rig.owed.open.value.isEmpty())
        assertTrue(rig.events.isEmpty())
    }

    @Test
    fun switchedOnByHandAfterwardsIsNotFought() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.drop()
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        rig.reconnect()
        advanceTimeBy(100)
        assertFalse(rig.device.pumping)

        // At the device itself: the app only sees the new state
        rig.device.pumping = true
        rig.device.showSwitches()
        advanceTimeBy(60_000)
        assertTrue(rig.device.pumping)
        assertEquals(1, rig.offWrites)
    }

    @Test
    fun switchingOnInTheAppTakesTheOpenSwitchOffBack() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = IllegalStateException("busy")
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(500)
        val on = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        assertTrue(on.offOnItsWay)
        on.send { setPump(true) }
        rig.device.failOff = null
        advanceTimeBy(60_000)
        assertTrue(rig.device.pumping)
        assertEquals(OffResult.TakenOver, owed.await())
        assertTrue(rig.events.isEmpty())
        assertEquals(false, rig.owed.takeOver(rig.device, SwitchPart.Pump)?.offOnItsWay, "nothing owed any more")
    }

    @Test
    fun withoutAConnectionNothingIsTakenOver() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.drop()
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        assertNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        rig.reconnect()
        advanceTimeBy(3_000)
        assertFalse(rig.device.pumping)
    }

    @Test
    fun aWarningThatIsTakenOverIsVoid() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(OwedOff.REPORT_MS + 100)
        assertEquals(listOf<OffEvent>(OffEvent.Unconfirmed(SwitchPart.Pump)), rig.events)
        rig.owed.takeOver(rig.device, SwitchPart.Pump)
        runCurrent()
        assertEquals(listOf(OffEvent.Unconfirmed(SwitchPart.Pump), OffEvent.TakenOver(SwitchPart.Pump)), rig.events)
    }

    /** The "off" arrived, but its notification got lost: what is written must not depend on the old "on". */
    @Test
    fun theSwitchOnDecidesOnAFreshReading() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.notifies = false
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        assertTrue(rig.device.state.value.pumpOn, "old state")
        val on = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        on.send { if (!state.value.pumpOn) setPump(true) }
        assertTrue(rig.device.pumping)
    }

    /** Not written, not done: the switch-off it had dropped has to come back. */
    @Test
    fun aSwitchOnThatFailsGivesTheSwitchOffBack() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        val on = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        assertFailsWith<IllegalStateException> { on.send { error("write failed") } }
        assertTrue(rig.owed.isOwed(rig.device.address, SwitchPart.Pump))

        // Once written there is nothing to give back
        assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump)).run {
            send { setPump(true) }
            giveBack()
        }
        assertFalse(rig.owed.isOwed(rig.device.address, SwitchPart.Pump))
    }

    /** Two switch-ons after one switch-off: the later one answers for it, whatever becomes of the first. */
    @Test
    fun aLaterSwitchOnReplacesTheEarlierOne() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        val first = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        val second = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        assertTrue(second.offOnItsWay)
        first.send { error("outdated") }
        first.giveBack()
        assertFalse(rig.owed.isOwed(rig.device.address, SwitchPart.Pump))
        second.giveBack()
        assertTrue(rig.owed.isOwed(rig.device.address, SwitchPart.Pump))
    }

    /** The "on" waits for the device; a switch-off that comes up meanwhile is what the user wants now. */
    @Test
    fun aSwitchOffDuringAPendingSwitchOnWins() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.owed.owe(rig.device, SwitchPart.Pump)
        val on = assertNotNull(rig.owed.takeOver(rig.device, SwitchPart.Pump))
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        val before = rig.device.commands.size
        on.send { setPump(true) }
        assertFalse("pump true" in rig.device.commands.drop(before))
    }

    @Test
    fun pumpAndHeaterAreOwedSeparately() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.setHeater(true)
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        rig.owed.switchOff(rig.device, SwitchPart.Heater)
        rig.owed.takeOver(rig.device, SwitchPart.Heater)
        rig.drop()
        rig.device.failOff = null
        rig.reconnect()
        advanceTimeBy(3_000)
        assertFalse(rig.device.pumping)
        assertTrue(rig.device.heating)
    }

    @Test
    fun aNewDeviceObjectWithTheSameAddressInheritsIt() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.drop()
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        rig.active.value = null
        advanceTimeBy(60_000)

        // Connected again from the list: another object, whose state does not show the pump yet
        val again = FakeVaporizer().apply { pumping = true }
        rig.active.value = again
        advanceTimeBy(100)
        assertFalse(again.pumping)
        assertTrue(rig.owed.open.value.isEmpty())
    }

    /** B9: a logger or the Bluetooth layer can throw an Error, not only an Exception. */
    @Test
    fun anErrorInTheWriteIsRepeatedLikeAnyFailure() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = NotImplementedError("NoClassDefFoundError")
        rig.owed.switchOff(rig.device, SwitchPart.Pump)
        advanceTimeBy(10_000)
        assertTrue(rig.device.pumping)
        // Logged once, not with every attempt
        assertEquals(listOf("Pump off: NoClassDefFoundError"), rig.log)
        rig.device.failOff = null
        advanceTimeBy(3_000)
        assertFalse(rig.device.pumping)
    }

    @Test
    fun aHeaterNobodySawOnIsOwedWithoutAWarning() = runTest {
        val rig = Rig(this)
        rig.drop()
        val owed = rig.owed.switchOff(rig.device, SwitchPart.Heater)
        advanceTimeBy(60_000)
        assertTrue(owed.isOpen)
        assertNull(rig.events.firstOrNull())
    }

    @Test
    fun settleEndsWithTheConnectionAndKeepsWhatIsOpen() = runTest {
        val rig = Rig(this)
        rig.device.setPump(true)
        rig.device.failOff = IllegalStateException("busy")
        rig.owed.owe(rig.device, SwitchPart.Pump)
        rig.active.value = null
        val settling = backgroundScope.launch { rig.owed.settle(rig.device) }
        advanceTimeBy(1_000)
        assertTrue(settling.isActive)
        rig.drop()
        advanceTimeBy(1_000)
        assertFalse(settling.isActive)
        assertTrue(rig.owed.isOwed(rig.device.address, SwitchPart.Pump))
    }
}
