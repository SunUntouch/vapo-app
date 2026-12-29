package sunny.app.sb.vapo.desktop

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.device.SwitchPart

/** Closing the window (inbox/vapo-app#137): the order, the questions, and that it closes whatever goes wrong. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppCloserTest {

    /** Notes what is called; [before] runs at the start of each part and can hang or fail. */
    private class FakeWork(
        override var heaterStaysOn: Boolean = false,
        override var notConfirmed: Set<SwitchPart> = emptySet(),
        private val before: suspend (part: String) -> Unit = {},
    ) : CloseWork {
        val done = mutableListOf<String>()

        private suspend fun part(name: String) {
            before(name)
            done += name
        }

        override suspend fun switchOff(heaterOff: Boolean) = part(if (heaterOff) "switch off with heater" else "switch off")
        override fun comeBack() {
            done += "reconnect"
        }
        override fun withoutWindow() {
            done += "without window"
        }
        override suspend fun save() = part("save")
        override suspend fun backUp() = part("back up")
        override suspend fun release() = part("release")
    }

    private fun TestScope.closer(work: FakeWork) =
        AppCloser(backgroundScope, work, exit = { work.done += "exit" })

    @Test
    fun theHelperEndsOnlyAfterEverythingIsSwitchedOffAndSaved() = runTest {
        val work = FakeWork()
        closer(work).requestClose()
        runCurrent()
        assertEquals(listOf("switch off", "save", "back up", "release", "exit"), work.done)
    }

    @Test
    fun aHeaterThatWouldStayOnIsAskedAbout() = runTest {
        for ((answer, expected) in listOf(true to "switch off with heater", false to "switch off")) {
            val work = FakeWork(heaterStaysOn = true)
            val closer = closer(work)
            closer.requestClose()
            runCurrent()
            assertEquals(CloseStep.AskAboutHeater, closer.step.value)
            assertEquals(emptyList(), work.done, "nothing happens before the answer")
            closer.switchOffAndQuit(heaterOff = answer)
            runCurrent()
            assertEquals(expected, work.done.first())
            assertEquals("exit", work.done.last())
        }
    }

    @Test
    fun cancelKeepsTheWindowOpen() = runTest {
        val work = FakeWork(heaterStaysOn = true)
        val closer = closer(work)
        closer.requestClose()
        closer.cancel()
        runCurrent()
        assertEquals(CloseStep.Open, closer.step.value)
        assertEquals(emptyList(), work.done)
    }

    @Test
    fun closingAgainWhileAskedSwitchesOffAndQuits() = runTest {
        val work = FakeWork(heaterStaysOn = true)
        val closer = closer(work)
        closer.requestClose()
        closer.requestClose()
        runCurrent()
        assertEquals("switch off with heater", work.done.first())
        assertEquals("exit", work.done.last())
    }

    @Test
    fun anUnconfirmedSwitchOffIsShownBeforeQuitting() = runTest {
        val work = FakeWork(notConfirmed = setOf(SwitchPart.Heater))
        val closer = closer(work)
        closer.requestClose()
        runCurrent()
        assertEquals(CloseStep.NotConfirmed(setOf(SwitchPart.Heater)), closer.step.value)
        assertEquals(listOf("switch off"), work.done, "still running")
        // The close button works here too
        closer.requestClose()
        runCurrent()
        assertEquals("exit", work.done.last())
    }

    @Test
    fun theUserCanStayAndTryAgain() = runTest {
        val work = FakeWork(notConfirmed = setOf(SwitchPart.Pump))
        val closer = closer(work)
        closer.requestClose()
        runCurrent()
        closer.stayOpen()
        assertEquals(CloseStep.Open, closer.step.value)
        assertEquals(listOf("switch off", "reconnect"), work.done)
        // Next time it is off
        work.notConfirmed = emptySet()
        closer.requestClose()
        runCurrent()
        assertEquals("exit", work.done.last())
    }

    @Test
    fun aPartThatHangsForeverDoesNotKeepTheWindowOpen() = runTest {
        for (hanging in listOf("switch off", "save", "back up", "release")) {
            // Not cancellable, like a file call on a network folder that does not answer
            val work = FakeWork(before = { if (it == hanging) withContext(NonCancellable) { delay(3_600_000) } })
            closer(work).requestClose()
            advanceTimeBy(AppCloser.SWITCH_OFF_MS + AppCloser.SAVE_MS + AppCloser.BACKUP_MS + AppCloser.RELEASE_MS)
            assertEquals("exit", work.done.last(), "$hanging hangs")
            assertFalse(hanging in work.done)
        }
    }

    @Test
    fun aPartThatFailsDoesNotKeepTheWindowOpen() = runTest {
        val work = FakeWork(before = { if (it == "back up" || it == "save") throw IOException("disk full") })
        closer(work).requestClose()
        runCurrent()
        assertEquals(listOf("switch off", "release", "exit"), work.done)
    }

    @Test
    fun theEndOfTheProcessSwitchesOffAlsoAHeaterSwitchedOnByHand() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val work = FakeWork(heaterStaysOn = true)
        val closer = AppCloser(scope, work, exit = {})
        closer.requestClose()
        closer.endNow()
        assertEquals(listOf("without window", "switch off with heater", "save"), work.done)
        scope.cancel()
    }

    /** At logoff a device that does not answer took all the time, and up to a minute of the session was lost. */
    @Test
    fun theEndOfTheProcessSavesAlsoWhenTheDeviceDoesNotAnswer() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val work = FakeWork(before = { if (it.startsWith("switch off")) awaitCancellation() })
        AppCloser(scope, work, exit = {}).endNow()
        assertEquals(listOf("without window", "save"), work.done)
        scope.cancel()
    }

    @Test
    fun theEndOfTheProcessWaitsOnlyForAMoment() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val closer = AppCloser(scope, FakeWork(before = { awaitCancellation() }), exit = {})
        val startedAt = System.nanoTime()
        closer.endNow()
        assertTrue((System.nanoTime() - startedAt) / 1_000_000 < AppCloser.END_NOW_MS + 1_500)
        scope.cancel()
    }

    @Test
    fun afterClosingInOrderTheEndOfTheProcessDoesNothing() = runTest {
        val work = FakeWork()
        val closer = closer(work)
        closer.requestClose()
        runCurrent()
        val before = work.done.toList()
        closer.endNow()
        assertEquals(before, work.done)
    }
}
