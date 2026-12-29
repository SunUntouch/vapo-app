package sunny.app.sb.vapo.app

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState

/** One short notification the user switched on, with its texts in the app language; see [AppNotices]. */
sealed interface AppNotice {
    val title: String
    val text: String

    /** The target temperature is reached. */
    data class Ready(override val title: String, override val text: String) : AppNotice

    /**
     * A workflow is over.
     *
     * @property cancelled ended by the user (or by the user's disconnect)
     * @property toldAsConnectionLost [ConnectionLost] tells the same event and names the workflow
     */
    data class RunEnded(
        override val title: String,
        override val text: String,
        val cancelled: Boolean,
        val toldAsConnectionLost: Boolean,
    ) : AppNotice

    /** The text of a "notice" step. */
    data class Hint(override val title: String, override val text: String) : AppNotice

    /** The connection dropped while the heater was on; [workflow] ran then and has ended with it (null = none). */
    data class ConnectionLost(override val title: String, override val text: String, val workflow: String?) : AppNotice

    /** A maintenance task is due; [id] keeps the notifications of different tasks apart. */
    data class Maintenance(override val title: String, override val text: String, val id: Int) : AppNotice
}

/**
 * What [EventWatch] looks at: the active device with its connection and heater, and the run.
 *
 * @property device identifies the active device object, null = none. Not its address: choosing the same device again after
 *   a disconnect gives a new object, and the old one's heater says nothing about it
 */
internal data class WatchedState(val device: Any?, val connection: ConnectionState?, val heaterOn: Boolean, val run: RunState)

/** What happened between two [WatchedState]s. */
internal sealed interface WatchedEvent {
    data class ConnectionLost(val workflow: String?) : WatchedEvent
    data class RunEnded(val run: RunState, val toldAsConnectionLost: Boolean) : WatchedEvent
}

/**
 * Finds "connection lost while heating" and "workflow over" in the states of device and run. Both in one place, because
 * a dropped connection also ends the workflow, and the two arrive in either order: only so it is
 * known that they are one event.
 *
 * Only a drop counts: when the user disconnects or changes to another device, the heater of the one before is no news
 * (what has to go off then is the matter of [OwedOff]).
 */
internal class EventWatch {
    private var previous: WatchedState? = null

    /** The heater was on while connected: a following drop counts as "lost while heating". */
    private var heating = false

    /** The workflow that ran while connected. */
    private var running: String? = null

    /** This workflow still ends on the device before: its end says nothing about the active one. */
    private var leftBehind: RunState.Running? = null

    /** The workflow whose end [WatchedEvent.ConnectionLost] has already told. */
    private var toldWith: String? = null

    fun update(now: WatchedState): List<WatchedEvent> {
        val before = previous ?: now
        previous = now
        if (now.device != before.device)
            leave(before)
        val ended = endedRun(before, now)
        val lostRun = ended is RunState.Failed && ended.reason == RunFailure.Disconnected
        val ownRun = (now.run as? RunState.Running)?.takeIf { it.workflow != leftBehind?.workflow }
        val events = mutableListOf<WatchedEvent>()
        // The run may see the drop before the connection shows it here, or while the app already connects again
        if (heating && (now.connection == ConnectionState.Disconnected || lostRun && leftBehind == null)) {
            heating = false
            toldWith = running
            events += WatchedEvent.ConnectionLost(running)
        } else if (now.connection == ConnectionState.Connected) {
            heating = now.heaterOn
            running = ownRun?.workflow?.name
        }
        if (ended != null) {
            events += WatchedEvent.RunEnded(ended, toldAsConnectionLost = lostRun && toldWith != null)
            toldWith = null
        }
        if (now.run !is RunState.Running || ownRun != null)
            leftBehind = null
        return events
    }

    private fun endedRun(before: WatchedState, now: WatchedState): RunState? =
        now.run.takeIf { it != before.run && it !is RunState.Running && it !is RunState.Idle }

    /** The device of [before] is not the active one any more. */
    private fun leave(before: WatchedState) {
        heating = false
        running = null
        leftBehind = before.run as? RunState.Running
    }
}

/**
 * The optional short notifications (page "Notifications" of the settings), the same on phone and PC
 * (inbox/vapo-app#148): temperature reached, workflow over, notices of a workflow, connection lost while heating, and
 * maintenance that is due. The platform only shows what [follow] sends.
 *
 * @param updateSettings stores that a maintenance task was reported (once per cycle)
 */
class AppNotices(
    private val controller: VapoController,
    private val settings: StateFlow<AppSettings>,
    private val sessions: StateFlow<List<SessionSummary>>,
    private val updateSettings: ((AppSettings) -> AppSettings) -> Unit,
    private val clock: () -> Long,
) {
    private val strings: Strings get() = stringsFor(settings.value.language)

    /** Every notification the user switched on, while it is collected. */
    fun follow(): Flow<AppNotice> = channelFlow {
        launch { followEvents() }
        launch { followHints() }
        launch { followReady() }
        launch { followMaintenance() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun ProducerScope<AppNotice>.followEvents() {
        val watch = EventWatch()
        val deviceState = controller.activeDevice.flatMapLatest { device ->
            if (device == null) flowOf(Triple(null, null, false))
            else combine(device.connectionState, device.state) { connection, state -> Triple(device, connection, state.heaterOn) }
        }
        combine(deviceState, controller.workflowRunner.state) { (device, connection, heaterOn), run -> device to WatchedState(device, connection, heaterOn, run) }
            .distinctUntilChanged()
            .collect { (device, now) ->
                watch.update(now).forEach { event ->
                    when (event) {
                        is WatchedEvent.ConnectionLost -> if (settings.value.notifyConnectionLost)
                            send(AppNotice.ConnectionLost(strings.connectionLostTitle, strings.connectionLostText(device?.let(::label) ?: APP_NAME), event.workflow))
                        is WatchedEvent.RunEnded -> if (settings.value.notifyWorkflowEnd)
                            send(runEnded(event.run, event.toldAsConnectionLost && settings.value.notifyConnectionLost))
                    }
                }
            }
    }

    private fun runEnded(run: RunState, told: Boolean): AppNotice.RunEnded {
        val s = strings
        val text = when (run) {
            is RunState.Finished -> s.finished(run.workflow.name)
            is RunState.Cancelled -> s.cancelled(run.workflow.name)
            is RunState.Failed -> s.failed(run.workflow.name, run.reason, unit())
            is RunState.Running, RunState.Idle -> ""
        }
        return AppNotice.RunEnded(APP_NAME, text, cancelled = run is RunState.Cancelled, toldAsConnectionLost = told)
    }

    private suspend fun ProducerScope<AppNotice>.followHints(): Unit = controller.workflowRunner.events.collect { text ->
        if (settings.value.notifyWorkflowHints)
            send(AppNotice.Hint((controller.workflowRunner.state.value as? RunState.Running)?.workflow?.name ?: APP_NAME, text))
    }

    /** "Temperature reached" once per target, after the quiet time from the settings. */
    private suspend fun ProducerScope<AppNotice>.followReady(): Unit = controller.activeDevice.filterNotNull().collectLatest { device ->
        val debouncer = ReadyDebouncer(this, { settings.value.readyQuietSec * MS_PER_SEC }) { target ->
            trySend(AppNotice.Ready(strings.readyTitle, strings.readyText(label(device), strings.degrees(target, unit()))))
        }
        try {
            combine(device.connectionState, device.state, settings.map { it.readyNotification }.distinctUntilChanged(), ::Triple)
                .collect { (connection, state, on) -> debouncer.follow(connection, state, on) }
        } finally {
            // Another device: a report still waiting belongs to the one before
            debouncer.pause()
        }
    }

    private fun ReadyDebouncer.follow(connection: ConnectionState, state: VaporizerState, on: Boolean) = when {
        // The last known state of a device without a connection is old
        connection != ConnectionState.Connected -> pause()
        on -> update(state.heaterOn, state.setpointReached, state.targetTemp)
        // Switching the setting off drops a waiting report
        else -> update(heaterOn = false, reached = false, target = null)
    }

    /** Reports each due task of the connected device once, and remembers that in the task until it is done again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun ProducerScope<AppNotice>.followMaintenance(): Unit = controller.activeDevice.collectLatest { device ->
        if (device == null)
            return@collectLatest
        device.connectionState.first { it == ConnectionState.Connected }
        val tasks = settings.map { if (it.maintenanceReminders) it.maintenance[device.address].orEmpty() else emptyList() }.distinctUntilChanged()
        // Days pass without any change in the data
        val hours = flow {
            while (true) {
                emit(Unit)
                delay(MAINTENANCE_CHECK_MS)
            }
        }
        combine(tasks, sessions, hours) { own, history, _ -> dueToReport(own, history, device.address, clock()) }.collect { due ->
            if (due.isEmpty())
                return@collect
            val s = strings
            due.forEach { status ->
                val name = label(device)
                send(AppNotice.Maintenance(s.maintenanceDue(status.task.name), "$name · " + s.maintenanceDueText(status.task.unit, status.usedText), (name + status.task.name).hashCode()))
            }
            val ids = due.map { it.task.id }.toSet()
            updateSettings { it.withReported(device.address, ids, clock()) }
        }
    }

    private fun unit(): TempUnit = TempUnit.resolve(settings.value.tempUnit, controller.activeDevice.value?.state?.value?.fahrenheit)

    private fun label(device: Vaporizer): String = settings.value.deviceLabel(device.address, device.model, strings)

    private companion object {
        const val MS_PER_SEC = 1_000L

        /** How often tasks counted in days are looked at during a long connection. */
        const val MAINTENANCE_CHECK_MS = 3_600_000L
    }
}

/** The [tasks] of [address] that are due and were not reported since they were done last. */
internal fun dueToReport(tasks: List<MaintenanceTask>, sessions: List<SessionSummary>, address: String, now: Long): List<MaintenanceStatus> =
    maintenanceOf(tasks, sessions, address, now).filter { it.due && it.task.notifiedAt < it.task.doneAt.coerceAtLeast(1) }

/** These settings with the tasks [ids] of the device [address] marked as reported at [now]. */
internal fun AppSettings.withReported(address: String, ids: Set<String>, now: Long): AppSettings =
    copy(maintenance = maintenance + (address to maintenance[address].orEmpty().map { if (it.id in ids) it.copy(notifiedAt = now) else it }))
