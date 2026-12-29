package sunny.app.sb.vapo.device

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.testing.FakeVaporizer

/** How soon an open switch-off is written again, and what must not be repeated (mutation probe, inbox/vapo-app#172). */
class OwedOffRepeatTest {
    private val device = FakeVaporizer()
    private val active = MutableStateFlow<Vaporizer?>(device)

    /** How long the phone was asleep: the clock went on, every delay stood still. */
    private var sleptMs = 0L

    private fun TestScope.followed(): OwedOff {
        val owed = OwedOff(clock = { testScheduler.currentTime + sleptMs })
        backgroundScope.launch { owed.follow(active) }
        return owed
    }

    /** Left before the lost "off" was noticed: the next connection writes it at once and does not count on the old write. */
    @Test
    fun theNextConnectionWritesOffAgainAtOnce() = runTest {
        val owed = followed()
        device.setPump(true)
        device.loseOffWrites = 1
        owed.switchOff(device, SwitchPart.Pump)
        advanceTimeBy(300)
        active.value = null
        advanceTimeBy(60_000)
        // Connected again from the list: another object for the same device
        val again = FakeVaporizer().apply { setPump(true) }
        active.value = again
        advanceTimeBy(100)
        assertFalse(again.pumping)
    }

    /** The pause between two attempts is over when the phone wakes up, not a whole pause later. */
    @Test
    fun theNextAttemptFollowsRightAfterThePhoneSlept() = runTest {
        val owed = followed()
        device.setPump(true)
        device.loseOffWrites = 1
        owed.switchOff(device, SwitchPart.Pump)
        // Just after the answer "still on", at the beginning of the pause
        advanceTimeBy(OwedOff.CONFIRM_MS + 100)
        assertTrue(device.pumping)
        sleptMs = 60_000
        advanceTimeBy(600)
        assertFalse(device.pumping)
    }

    @Test
    fun aSwitchOnIsNotRepeatedOverANewerSwitchOff() = runTest {
        val owed = followed()
        val on = assertNotNull(owed.takeOver(device, SwitchPart.Heater))
        on.send { setHeater(true) }
        owed.switchOff(device, SwitchPart.Heater)
        on.sendAgain { setHeater(true) }
        assertFalse(device.heating)
        advanceTimeBy(10_000)
        assertFalse(device.heating)
    }
}
