package sunny.app.sb.vapo.device

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.ConnectionState

/** What the app switches off on a device and must not lose on the way. */
enum class SwitchPart {
    Pump,
    Heater;

    /** Whether [state] shows this part switched on. */
    fun isOn(state: VaporizerState): Boolean = if (this == Pump) state.pumpOn else state.heaterOn

    internal suspend fun switchOff(device: Vaporizer) = if (this == Pump) device.setPump(false) else device.setHeater(false)
}

/** How an owed switch-off ended. */
enum class OffResult {
    /** The device reported off. */
    Off,

    /** Someone switched the part on again on purpose ([OwedOff.takeOver]), so nothing is owed any more. */
    TakenOver,
}

/** What the user should hear about an owed switch-off, see [OwedOff.events]. */
sealed interface OffEvent {
    val part: SwitchPart

    /** The device has not reported off for [OwedOff.REPORT_MS]; it may still be running. The app keeps trying. */
    data class Unconfirmed(override val part: SwitchPart) : OffEvent

    /** Off after all: after an [Unconfirmed], or caught up with after a reconnect. */
    data class OffLate(override val part: SwitchPart) : OffEvent

    /** Someone switched it on again on purpose after an [Unconfirmed]: that warning is void. */
    data class TakenOver(override val part: SwitchPart) : OffEvent
}

/**
 * "Still has to go off" list for the pump and the heater, per device address (inbox/vapo-app#134).
 *
 * Why: a switch-off is one Bluetooth write, and it can fail (connection lost, stack busy, coroutine
 * cancelled) or be ignored by the device. Sent only once, the device then runs on while the app says
 * "stopped". So every switch-off of the app is noted here first ([owe]) and stays until the device
 * itself **reports** off:
 *
 * - [switchOff] notes it and sends it at once.
 * - [follow] checks the answer, writes again every [RETRY_MS] while the device is connected, and
 *   catches up after a reconnect, also through a new [Vaporizer] object for the same address.
 * - [settle] does the same for a device that is about to be disconnected.
 *
 * **Who owns "on"?** Whoever switched the part on last. The app (a tap, a workflow step) says so with
 * [takeOver], which drops the open switch-off, and writes "on" through its result ([SwitchOn.send]).
 * Only while connected: an "on" that cannot be sent must not drop the "off". A switch-on at the device itself
 * needs no such call: once the device has reported off, nothing is owed, so a later "on" is never
 * fought. Only a part that is on in the *first fresh reading* after a reconnect is switched off (once),
 * because the app cannot tell whether it has been running since the connection was lost.
 *
 * **Fresh reading:** right after a connect or a write, [Vaporizer.state] can still be the old one. Off
 * counts only when the state changed from on to off after the write, or when the device was asked again
 * ([Vaporizer.refreshSwitches]).
 *
 * Kept in memory only.
 *
 * @param clock sleep-proof clock (ms) for the pauses between two attempts
 * @param log takes texts for the run log: errors and the markers [LATE_HEATER_OFF] / [LATE_PUMP_OFF]
 */
class OwedOff(
    private val clock: () -> Long = { sunny.app.sb.vapo.util.realtimeMillis() },
    private val log: (String) -> Unit = {},
) {
    /** One connection of one device object; another object or a later connection is a different link. */
    private data class Link(val device: Vaporizer, val connection: Int)

    /** An "off" that went out over [link]. [wasOn] = the device was reported on right before. */
    private data class Written(val link: Link, val wasOn: Boolean, val atMs: Long)

    /** One open switch-off; wait for its end with [await]. */
    inner class Owed internal constructor(val address: String, val part: SwitchPart, device: Vaporizer) {
        private val result = CompletableDeferred<OffResult>()
        private val bornOn = device.link()

        /** One writer at a time: the caller of [switchOff] and [follow] must not both send. */
        private val sending = Mutex()

        /** The last "off" that went out and is not refuted yet, null = has to be written (again). */
        @Volatile
        private var written: Written? = null

        /** The user already heard that this one is not confirmed. */
        @Volatile
        private var warned = false

        @Volatile
        private var lastError: String? = null

        val isOpen: Boolean get() = !result.isCompleted

        /** Suspends until it is over; with [withinMs] at most that long, then null (still open). */
        suspend fun await(withinMs: Long): OffResult? = withTimeoutOrNull(withinMs) { result.await() }

        suspend fun await(): OffResult = result.await()

        internal fun close(how: OffResult): Boolean {
            _open.update { it - this }
            return result.complete(how)
        }

        internal fun takeOver() {
            if (close(OffResult.TakenOver) && warned)
                _events.tryEmit(OffEvent.TakenOver(part))
        }

        /** Waits for an "off" that is being written right now; once this one is closed, none follows. */
        internal suspend fun awaitWritten() = sending.withLock { }

        /** Writes "off" unless it is on its way already. A started write is never cancelled halfway. */
        internal suspend fun send(device: Vaporizer): Boolean = withContext(NonCancellable) {
            sending.withLock {
                if (!isOpen || !device.isConnected())
                    return@withContext false
                if (written?.link == device.link())
                    return@withContext true
                val wasOn = part.isOn(device.state.value)
                val error = failureOf { part.switchOff(device) }
                if (error != null) {
                    // The same error every few seconds would only flood the run log
                    if (error != lastError)
                        log("$part off: $error")
                    lastError = error
                    return@withContext false
                }
                written = Written(device.link(), wasOn, clock())
                if (wasOn && !part.isOn(device.state.value))
                    confirmed(device)
                true
            }
        }

        /** One attempt: write (if needed) and check what the device says. Leaves it open if it is not off. */
        internal suspend fun attempt(device: Vaporizer) {
            val reconnected = device.link() != bornOn && written?.link != device.link()
            // It may have gone off by itself meanwhile: then there is nothing to write
            if (reconnected && reportsOff(device))
                confirmed(device)
            else if (send(device))
                check(device)
        }

        private suspend fun check(device: Vaporizer) {
            val sent = written ?: return
            val changed = sent.wasOn &&
                withTimeoutOrNull(CONFIRM_MS) { device.state.first { !part.isOn(it) } } != null
            if (!changed) {
                // Shown off already before the write, or no notification: that may be an old state, so
                // give the device a moment (an immediate read can return the old value), then ask it
                pauseUntil(sent.atMs + CONFIRM_MS)
                if (!reportsOff(device)) {
                    written = null
                    return
                }
            }
            confirmed(device)
        }

        /** Asks the device now; false also when it does not answer. */
        private suspend fun reportsOff(device: Vaporizer): Boolean =
            device.isConnected() && device.refreshSwitches() && !part.isOn(device.state.value)

        private fun confirmed(device: Vaporizer) {
            val caughtUp = written != null && device.link() != bornOn
            if (!close(OffResult.Off))
                return
            if (caughtUp)
                log(if (part == SwitchPart.Heater) LATE_HEATER_OFF else LATE_PUMP_OFF)
            if (caughtUp || warned)
                _events.tryEmit(OffEvent.OffLate(part))
        }

        /**
         * Tells the user after [REPORT_MS] (or [atOnce]) that it is not confirmed. Not for a heater
         * that was off as far as anyone knows: "heater off at the end" is owed after every such run.
         */
        internal suspend fun warnIfOpen(atOnce: Boolean = false) {
            if (!atOnce && await(REPORT_MS) != null)
                return
            if (warned || !isOpen || part == SwitchPart.Heater && !bornOn.device.state.value.heaterOn)
                return
            warned = true
            _events.tryEmit(OffEvent.Unconfirmed(part))
        }
    }

    private data class Key(val address: String, val part: SwitchPart)

    /**
     * The latest wish for one part, "on" or "off". [number] rises with every one, so an "on" that had to wait sees
     * that it is outdated, also when the newer "off" is through already. [dropped] is the switch-off taken over by
     * an "on" that is not written yet.
     */
    internal data class Wish(val number: Long = 0, val dropped: Owed? = null)

    private val wishes = MutableStateFlow<Map<Key, Wish>>(emptyMap())

    /** A deliberate "on" for [part] of [device], from [takeOver]. Has to end in [send] or [giveBack]. */
    inner class SwitchOn internal constructor(val device: Vaporizer, val part: SwitchPart, private val wish: Wish) {
        /** A switch-off was open: its "off" may have reached the device although the state still says "on". */
        val offOnItsWay: Boolean get() = wish.dropped != null

        private val key = Key(device.address, part)

        private val isLatest: Boolean get() = wishes.value[key] == wish

        /** Nobody has decided about this part again since this "on". */
        val isCurrent: Boolean get() = wishes.value[key]?.number == wish.number

        /**
         * Writes "on" with [write]. After a dropped switch-off it first waits for an "off" that is still
         * being written, and asks the device if the state says "on": the Venty sends no mode the state shows
         * already ([VentyDevice.heatModePlan]), so on the old state the "on" would silently be left out.
         *
         * A switch-off or another "on" that came up meanwhile is newer and wins: then nothing is written. If
         * "on" cannot be written (error, cancelled while waiting), the dropped switch-off is owed again.
         */
        suspend fun send(write: suspend Vaporizer.() -> Unit) {
            try {
                if (wish.dropped != null) {
                    withTimeoutOrNull(WRITE_TIMEOUT_MS) { wish.dropped.awaitWritten() }
                    if (part.isOn(device.state.value))
                        device.refreshSwitches()
                }
                if (!isLatest)
                    return
                device.write()
                // Still the latest wish, but there is nothing to give back any more
                wishes.update { all -> if (all[key] == wish) all + (key to wish.copy(dropped = null)) else all }
            } finally {
                giveBack()
            }
        }

        /** Writes an "on" again that did not arrive, unless there is a newer wish. After [send]. */
        suspend fun sendAgain(write: suspend Vaporizer.() -> Unit) {
            if (isCurrent)
                device.write()
        }

        /** Does without the "on": the switch-off it had dropped is owed again, unless there is a newer wish. */
        fun giveBack() {
            if (offOnItsWay && isLatest)
                owe(device, part)
        }
    }

    /** Notes a newer wish for [part] at [address]; [dropped] = the switch-off an "on" takes over. */
    private fun newWish(address: String, part: SwitchPart, dropped: (Wish) -> Owed?): Wish {
        val key = Key(address, part)
        return wishes.updateAndGet { all ->
            val last = all[key] ?: Wish()
            all + (key to Wish(last.number + 1, dropped(last)))
        }.getValue(key)
    }

    private val _open = MutableStateFlow<List<Owed>>(emptyList())

    /** All open switch-offs. */
    val open: StateFlow<List<Owed>> = _open.asStateFlow()

    private val _events = MutableSharedFlow<OffEvent>(extraBufferCapacity = 8)

    /** Not confirmed / off after all, for messages and notifications. */
    val events: SharedFlow<OffEvent> = _events.asSharedFlow()

    private val workers = MutableStateFlow(0)

    /** How many switch-offs are being worked on over a connection right now (> 0: keep the CPU awake). */
    val working: StateFlow<Int> = workers.asStateFlow()

    fun isOwed(address: String, part: SwitchPart): Boolean = _open.value.any { it.address == address && it.part == part }

    /** Notes that [part] of [device] has to go off, without sending; an open one is continued. */
    fun owe(device: Vaporizer, part: SwitchPart): Owed {
        val new = Owed(device.address, part, device)
        fun isSame(other: Owed) = other.address == device.address && other.part == part
        newWish(device.address, part) { null }
        return _open.updateAndGet { list -> if (list.any(::isSame)) list else list + new }.first(::isSame)
    }

    /**
     * Notes that [part] of [device] has to go off and sends it, if connected. Returns after the write;
     * [Owed.await] tells whether the device took it. Never throws because of a failed write.
     */
    suspend fun switchOff(device: Vaporizer, part: SwitchPart): Owed = owe(device, part).also { it.send(device) }

    /**
     * [part] of [device] is being switched on on purpose: drops an open switch-off and returns what writes
     * the "on". Call it right when the wish comes up, not later in a coroutine: it must not drop a newer
     * switch-off. Without a connection nothing can be switched on: then null, and the switch-off stays owed.
     */
    fun takeOver(device: Vaporizer, part: SwitchPart): SwitchOn? {
        if (!device.isConnected())
            return null
        val open = _open.value.firstOrNull { it.address == device.address && it.part == part }
        open?.takeOver()
        // Or the one an earlier "on" has dropped but not made up for yet: this "on" replaces that one
        return SwitchOn(device, part, newWish(device.address, part) { last -> open ?: last.dropped })
    }

    /** Works off the open switch-offs of the [active] device, whenever it is connected. Runs until cancelled. */
    suspend fun follow(active: Flow<Vaporizer?>): Unit = coroutineScope {
        launch { forEachNew({ true }) { it.warnIfOpen() } }
        active.collectLatest { device ->
            if (device != null)
                forEachNew({ it.address == device.address }) { work(device, it) }
        }
    }

    private suspend fun forEachNew(isWanted: (Owed) -> Boolean, action: suspend (Owed) -> Unit): Unit = coroutineScope {
        val seen = mutableSetOf<Owed>()
        _open.collect { list ->
            seen.retainAll(list.toSet())
            list.filter { isWanted(it) && seen.add(it) }.forEach { launch { action(it) } }
        }
    }

    private suspend fun work(device: Vaporizer, owed: Owed) {
        while (owed.isOpen) {
            device.connectionState.first { it == ConnectionState.Connected }
            workers.update { it + 1 }
            try {
                owed.attempt(device)
                if (owed.isOpen)
                    pauseUntil(clock() + RETRY_MS)
            } finally {
                workers.update { it - 1 }
            }
        }
    }

    /**
     * Before the connection of [device] is closed on purpose: tries everything still owed to it until
     * the device confirms. Ends when nothing is open or the connection is gone; the caller limits the
     * time. What stays open is caught up with on the next connection.
     */
    suspend fun settle(device: Vaporizer): Unit = coroutineScope {
        _open.value.filter { it.address == device.address }.forEach { owed ->
            launch {
                while (owed.isOpen && device.isConnected()) {
                    owed.attempt(device)
                    if (owed.isOpen)
                        pauseUntil(clock() + SETTLE_RETRY_MS)
                }
            }
        }
    }

    /**
     * Waits until [endMs] on the sleep-proof [clock]. Short delays, because the time of [delay] stands
     * still while the phone sleeps: after waking up it is not late by more than one of them.
     */
    private suspend fun pauseUntil(endMs: Long) {
        while (true) {
            val left = endMs - clock()
            if (left <= 0)
                return
            delay(minOf(left, PAUSE_TICK_MS))
        }
    }

    private fun Vaporizer.isConnected() = connectionState.value == ConnectionState.Connected

    private fun Vaporizer.link() = Link(this, connectionCount.value)

    companion object {
        /** Time the device gets to report off after the write before it is asked. */
        const val CONFIRM_MS = 1_000L

        /** Pause between two attempts while connected. */
        const val RETRY_MS = 2_000L

        /** Pause between two attempts while the connection is only held open for them ([settle]). */
        const val SETTLE_RETRY_MS = 300L

        /** After this time without "off" the user is told ([OffEvent.Unconfirmed]). */
        const val REPORT_MS = 8_000L

        /** Longest wait for an "off" that is being written; a Bluetooth operation fails after 5 s. */
        private const val WRITE_TIMEOUT_MS = 5_000L

        private const val PAUSE_TICK_MS = 500L

        /** Run log marker (an `Error` entry, readable by older versions): heater switched off after reconnecting. */
        const val LATE_HEATER_OFF = "late-heater-off"

        /** The same for the pump. */
        const val LATE_PUMP_OFF = "late-pump-off"
    }
}

/**
 * The error text of [write], null = it went through. Catches [Throwable] on purpose: also a linkage
 * error in a logger or a timeout inside the Bluetooth layer (a CancellationException) must lead to the
 * next attempt instead of a lost switch-off. Only for a [NonCancellable] context.
 */
@Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // see above
private suspend fun failureOf(write: suspend () -> Unit): String? =
    try {
        write()
        null
    } catch (e: Throwable) {
        e.message ?: e.toString()
    }

/** Notes the switch-off right away (it cannot get lost with the coroutine) and sends it in [scope]. */
fun OwedOff.switchOffIn(scope: CoroutineScope, device: Vaporizer, part: SwitchPart): OwedOff.Owed =
    owe(device, part).also { owed -> scope.launch { owed.send(device) } }
