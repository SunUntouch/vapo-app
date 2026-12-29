package sunny.app.sb.vapo.desktop

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.connectTutorialDevice
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Start of the whole desktop app in a scratch folder, without the BLE helper (its path is a system property that
 * the tests do not set): only demo devices, no window.
 */
class DesktopAppStartTest {

    private val dir: File = Files.createTempDirectory("vapo-start").toFile()
    private var app: DesktopApp? = null

    @AfterTest
    fun cleanUp() {
        app?.close()
        app?.scope?.cancel()
        dir.deleteRecursively()
    }

    private suspend fun start(): DesktopApp {
        val started = DesktopApp(dir, "test").also { app = it }
        started.start()
        withTimeout(READY_MS) { started.ready.await() }
        return started
    }

    @Test
    fun aFirstStartCreatesTheExamplesAndOffersTheTour() = runBlocking {
        val app = start()
        assertTrue(app.settings.settings.value.tutorial.offerPending)
        assertTrue(File(dir, WorkflowRepository.FILE).isFile)
        assertTrue(app.storageProblems.notice.value.isEmpty)
    }

    /** Another program holds settings.json at start: the app opens, but never writes its defaults over the file (#138). */
    @Test
    fun aSettingsFileInUseSurvivesTheStart() = runBlocking {
        // Only Windows refuses to read a locked file; the shared LoadGuardTest covers the logic everywhere
        if (!System.getProperty("os.name").startsWith("Windows"))
            return@runBlocking
        val text = """{"pumpBurstSec":9}"""
        val file = File(dir, SettingsRepository.FILE).apply { writeText(text) }
        val app = RandomAccessFile(file, "rw").use { other -> other.channel.lock().use { start() } }

        assertEquals(setOf(StoredData.Settings), app.storageProblems.notice.value.unreadable)
        // The file is free again, and the user changes something
        withContext(app.scope.coroutineContext) { app.settings.update { it.copy(pumpBurstSec = 3) } }
        delay(SETTLE_MS)
        assertEquals(text, file.readText())
        assertTrue(app.workflows.workflows.value.isNotEmpty(), "the other files were loaded all the same")
    }

    /** A remembered real device, but no Bluetooth helper: that was an exception in the click handler (#137, C7). */
    @Test
    fun aRealDeviceWithoutTheHelperIsJustNotReachable() = runBlocking {
        val app = start()
        withContext(app.scope.coroutineContext) {
            app.controller.connect(FoundDevice("C1:23:45:67:89:AB", "S&B VOLCANO", 0, DeviceModel.VolcanoHybrid))
        }
        withTimeout(READY_MS) {
            app.controller.waitingForBluetooth.first { it }
            app.controller.message.first { it == AppMessage.BluetoothUnavailable }
        }
        withContext(app.scope.coroutineContext) { app.controller.disconnect() }
    }

    /** The switches of the page "Notifications" had no listener on the PC (#148): a whole workflow on the simulated Volcano. */
    @Test
    fun aWorkflowIsToldAsTheSettingsSay() = runBlocking {
        val shown = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val app = DesktopApp(dir, "test", showWith = object : DesktopNotifier {
            override fun show(title: String, text: String, warning: Boolean) {
                shown.trySend(title to text)
            }
        }).also { this@DesktopAppStartTest.app = it }
        app.start()
        withTimeout(READY_MS) { app.ready.await() }
        val workflow = Workflow(name = "Bong", steps = listOf(WorkflowStep.Notify("Lid on")))
        withContext(app.scope.coroutineContext) {
            app.settings.update { it.copy(notifyWorkflowHints = true, notifyWorkflowEnd = true) }
            app.controller.connectAndStart(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, "Demo", 0, DeviceModel.VolcanoHybrid), workflow)
        }
        withTimeout(READY_MS) {
            assertEquals("Bong" to "Lid on", shown.receive())
            assertEquals(stringsFor(app.settings.settings.value.language).finished("Bong"), shown.receive().second)
        }
        withContext(app.scope.coroutineContext) { app.controller.disconnect() }
    }

    /**
     * The window closes in the middle of a workflow (#137, A5 + F19): pump and heater of the simulated Volcano are
     * off, although this workflow leaves the heater on at its end, and the session is stored up to the last moment.
     */
    @Test
    fun closingEndsTheWorkflowAndStoresTheSession() = runBlocking {
        val app = start()
        val device = runWorkflow(app)

        val exited = CompletableDeferred<Unit>()
        withContext(app.scope.coroutineContext) { AppCloser(app.scope, app.closeWork, exit = { exited.complete(Unit) }).requestClose() }
        withTimeout(READY_MS) { exited.await() }
        assertEverythingOffAndStored(app, device)
    }

    /**
     * Windows logs off (#137): the event thread soon blocks in a call to AWT's Windows thread, which waits for the
     * end of the program. Seen in a real window: nothing was switched off, the process just ended after 5 s.
     */
    @Test
    fun theEndOfWindowsSwitchesOffAlsoWithABlockedEventThread() = runBlocking {
        val app = start()
        val device = runWorkflow(app)
        val released = CountDownLatch(1)
        val blocked = CompletableDeferred<Unit>()
        SwingUtilities.invokeLater {
            blocked.complete(Unit)
            released.await()
        }
        blocked.await()
        try {
            withContext(Dispatchers.IO) { AppCloser(app.scope, app.closeWork, exit = {}).endNow() }
            assertEverythingOffAndStored(app, device)
        } finally {
            released.countDown()
        }
    }

    /** "Reconnect" after closing without a connection: the device whose heater is still open counts (#137). */
    @Test
    fun comingBackConnectsTheDeviceThatStillHasToGoOff() = runBlocking {
        val app = start()
        val device = runWorkflow(app)
        withContext(app.scope.coroutineContext) { app.controller.disconnect() }
        withTimeout(READY_MS) { device.connectionState.first { it == ConnectionState.Disconnected } }
        withContext(app.scope.coroutineContext) {
            app.controller.owedOff.owe(device, SwitchPart.Heater)
            assertNull(app.controller.activeDevice.value)
            app.closeWork.switchOff(heaterOff = false)
            assertEquals(setOf(SwitchPart.Heater), app.closeWork.notConfirmed)
            app.closeWork.comeBack()
        }
        val again = withTimeout(READY_MS) { app.controller.activeDevice.filterNotNull().first() }
        assertEquals(device.address, again.address)
        withTimeout(READY_MS) { app.controller.owedOff.open.first { it.isEmpty() } }
        assertFalse(again.state.value.heaterOn)
        withContext(app.scope.coroutineContext) { app.controller.disconnect() }
    }

    /** Connects the simulated Volcano and starts a workflow that has pump and heater on. */
    private suspend fun runWorkflow(app: DesktopApp): Vaporizer {
        withContext(app.scope.coroutineContext) { app.controller.connectTutorialDevice() }
        val device = withTimeout(READY_MS) { app.controller.activeDevice.filterNotNull().first() }
        withTimeout(READY_MS) { device.connectionState.first { it == ConnectionState.Connected } }
        val steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Pump(60))
        withContext(app.scope.coroutineContext) { app.controller.startWorkflow(Workflow(id = "w", name = "W", steps = steps, heaterOffAtEnd = false)) }
        withTimeout(READY_MS) {
            device.state.first { it.heaterOn && it.pumpOn }
            app.sessionRecorder.live.first { it?.heated == true }
        }
        return device
    }

    private fun assertEverythingOffAndStored(app: DesktopApp, device: Vaporizer) {
        assertFalse(device.state.value.pumpOn)
        assertFalse(device.state.value.heaterOn)
        assertEquals(ConnectionState.Disconnected, device.connectionState.value)
        assertEquals(emptySet(), app.closeWork.notConfirmed)
        assertNull(app.sessionRecorder.live.value, "the session is finished, not only saved in between")
        val stored = File(dir, "sessions.json").readText()
        assertTrue(app.sessions.summaries.value.single().id in stored, stored)
    }

    private companion object {
        const val READY_MS = 20_000L
        const val SETTLE_MS = 300L
    }
}
