package sunny.app.sb.vapo.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRecorder
import sunny.app.sb.vapo.workflow.WorkflowRunner

/**
 * When a recording may start and how it ends: by hand, or by itself with the heater. What is recorded is the
 * [recorder]'s job.
 *
 * @param stopOnHeaterOff setting "end the recording when the heater is switched off" (read on every check)
 */
internal class RecordingMode(
    private val recorder: WorkflowRecorder,
    private val active: StateFlow<Vaporizer?>,
    private val workflowRunner: WorkflowRunner,
    private val bleLog: BleLog,
    private val report: (AppMessage) -> Unit,
    private val stopOnHeaterOff: () -> Boolean,
) {
    private val _autoRecorded = MutableStateFlow<Workflow?>(null)

    /** Workflow draft of a recording that ended by itself, until [consumeAutoRecorded]. */
    val autoRecorded: StateFlow<Workflow?> = _autoRecorded.asStateFlow()

    fun start() {
        val device = active.value
        when {
            device == null || device.connectionState.value != ConnectionState.Connected -> report(AppMessage.NoDevice)
            workflowRunner.isRunning -> report(AppMessage.BusyWorkflow)
            else -> recorder.start(device)
        }
    }

    fun stop(): Workflow? =
        recorder.stop().also { if (it == null) report(AppMessage.NothingRecorded) }

    fun consumeAutoRecorded() {
        _autoRecorded.value = null
    }

    /** While recording: if enabled, a heater on → off change ends the recording. Runs until cancelled. */
    suspend fun followHeater() {
        recorder.state.map { it is RecorderState.Recording }.distinctUntilChanged().collectLatest { recording ->
            val device = active.value
            if (!recording || device == null) return@collectLatest
            var wasOn = device.state.value.heaterOn
            device.state.collect { s ->
                if (wasOn && !s.heaterOn && stopOnHeaterOff() && recorder.isRecording) {
                    bleLog.info("recording: heater off → stop")
                    recorder.stop()?.let { _autoRecorded.value = it }
                }
                wasOn = s.heaterOn
            }
        }
    }
}

/** Starts the recording mode on the active device. */
fun VapoController.startRecording() = recording.start()

/** Ends the recording and returns the workflow draft (not saved yet). */
fun VapoController.stopRecording(): Workflow? = recording.stop()

fun VapoController.discardRecording() = recorder.discard()

/** The UI has taken over [VapoController.autoRecorded]. */
fun VapoController.consumeAutoRecorded() = recording.consumeAutoRecorded()
