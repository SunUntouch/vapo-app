package sunny.app.sb.vapo.app

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import sunny.app.sb.vapo.workflow.RunState

/**
 * What a sleeping phone or PC would hold up, with the pump or the heater on; empty = nothing. That is a workflow, the pump with a
 * time limit, a balloon measurement, every switch-off that comes by itself ("heater off in N minutes", the safety limit, the idle
 * hose) and a switch-off on its way.
 *
 * Another value means that something new began, also the next step of a workflow: whoever stays awake only for a limited time
 * starts that time anew then.
 */
fun VapoController.timedWork(): Flow<Set<String>> = combine(
    workflowRunner.state,
    pumpAutoStopInSec,
    balloonMeasureMs,
    heaterOffInSec,
    owedOff.working,
) { run, pumpStopIn, measuring, heaterOffIn, switchingOff ->
    setOfNotNull(
        (run as? RunState.Running)?.let { "workflow step ${it.planIndex}" },
        "pump limit".takeIf { pumpStopIn != null },
        "balloon".takeIf { measuring != null },
        "heater off later".takeIf { heaterOffIn != null },
        "switch-off".takeIf { switchingOff > 0 },
    )
}.combine(safety.armed) { work, watching -> if (watching) work + "safety limit" else work }
    .combine(hose.idleOffInSec) { work, idleOffIn -> if (idleOffIn != null) work + "idle hose" else work }
    .distinctUntilChanged()
