package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.sim.widgetDeviceChoices
import sunny.app.sb.vapo.util.realtimeMillis
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.fits

/** Which device a workflow started from outside the app (widget, app icon shortcut) runs on, see [startTarget]. */
sealed interface StartTarget {
    /** Clear: [known] is the device. */
    data class Device(val known: KnownDevice) : StartTarget

    /** Not clear: the user has to choose one of [choices]; empty = the workflow fits none of the known devices. */
    data class Ask(val choices: List<KnownDevice>) : StartTarget
}

/**
 * The device for [workflow], tapped in a widget or shortcut (inbox/vapo-app#148). A start connects a real heater, so it
 * never takes just any known device:
 * - [madeFor] (the device the widget shows) if the workflow fits it, and no other one,
 * - without such a device: the active one ([activeAddress]) if the workflow fits it, else the only known device it fits,
 * - in every other case the user is asked.
 */
fun startTarget(workflow: Workflow, madeFor: String?, activeAddress: String?, settings: AppSettings): StartTarget {
    fun fitting(address: String?) = settings.knownOrDemo(address)?.takeIf { workflow.fits(it.model) }
    val choices = settings.widgetDeviceChoices().filter { workflow.fits(it.model) }
    val device = if (madeFor != null) fitting(madeFor) else fitting(activeAddress) ?: choices.singleOrNull()
    return device?.let(StartTarget::Device) ?: StartTarget.Ask(choices)
}

/** Asked in the app: on which of [choices] the [workflow] is started. */
data class StartQuestion(val workflow: Workflow, val choices: List<KnownDevice>)

/**
 * Starts workflows for the widgets and shortcuts, or holds the [question] the app shows when the device is not clear.
 * One tap on the answer connects and heats, so the question is only open while it is fresh: for [QUESTION_LIFE_MS], and
 * until the user connects or disconnects a device in another way.
 *
 * @param workflow the stored workflow with an id, null = deleted meanwhile
 * @param clock monotonic milliseconds that go on while the phone sleeps
 * @param onQuestionClosed called when a question is over, answered or not: whatever points to it has to go
 */
class OutsideStarts(
    private val controller: VapoController,
    private val scope: CoroutineScope,
    private val settings: () -> AppSettings,
    private val workflow: (id: String) -> Workflow?,
    private val clock: () -> Long = ::realtimeMillis,
    private val onQuestionClosed: () -> Unit = {},
) {
    private val _question = MutableStateFlow<StartQuestion?>(null)

    /** The open question, null = none. */
    val question: StateFlow<StartQuestion?> = _question.asStateFlow()

    private var askedAt = 0L

    /** [VapoController.connectionChoices] when the question was asked. */
    private var askedAfter = 0

    /** Closes the question in time. */
    private var closing: Job? = null

    /**
     * Starts the workflow [id] on the device of [startTarget], connecting it first if needed. False = nothing was
     * started or connected; the app has to be opened, where the [question] or a message says how to go on.
     */
    fun start(id: String, madeFor: String?): Boolean {
        // A question that is still open belongs to an older tap
        dismiss()
        val chosen = workflow(id) ?: return false
        val refusal = when {
            chosen.hasUnknownStep -> AppMessage.WorkflowNotUnderstood(chosen.name)
            chosen.hasTooManySteps -> AppMessage.WorkflowTooLong(chosen.name)
            else -> null
        }
        if (refusal != null) {
            controller.report(refusal)
            return false
        }
        when (val target = startTarget(chosen, madeFor, controller.activeDevice.value?.address, settings())) {
            is StartTarget.Device -> run(chosen, target.known)
            is StartTarget.Ask -> {
                if (target.choices.isEmpty())
                    controller.report(AppMessage.NoFittingDevice(chosen.name))
                else
                    ask(StartQuestion(chosen, target.choices))
                return false
            }
        }
        return true
    }

    private fun ask(question: StartQuestion) {
        askedAt = clock()
        askedAfter = controller.connectionChoices.value
        _question.value = question
        closing = scope.launch {
            withTimeoutOrNull(QUESTION_LIFE_MS) { controller.connectionChoices.first { it != askedAfter } }
            dismiss()
        }
    }

    /** The answer to the [question]: starts the workflow on [device], unless the question is too old. */
    fun answer(device: KnownDevice) {
        dropOldQuestion()
        val open = _question.value ?: return
        dismiss()
        run(open.workflow, device)
    }

    /**
     * Closes a question whose time is over. It closes itself, but timers stand still while the phone sleeps: to be called
     * when the app comes to the front.
     */
    fun dropOldQuestion() {
        if (clock() - askedAt >= QUESTION_LIFE_MS || controller.connectionChoices.value != askedAfter)
            dismiss()
    }

    /** Closes the [question] without starting anything. */
    fun dismiss() {
        closing?.cancel()
        closing = null
        if (_question.value == null)
            return
        _question.value = null
        onQuestionClosed()
    }

    private fun run(workflow: Workflow, known: KnownDevice) {
        val active = controller.activeDevice.value
        if (active?.address == known.address && active.connectionState.value == ConnectionState.Connected)
            controller.startWorkflow(workflow)
        else
            controller.connectAndStart(FoundDevice(known.address, known.name, rssi = 0, known.model), workflow)
    }

    companion object {
        /** How long a [question] stays open. */
        const val QUESTION_LIFE_MS = 120_000L
    }
}
