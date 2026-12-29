package sunny.app.sb.vapo.workflow

import sunny.app.sb.vapo.settings.WorkflowSort

/**
 * Orders [list] for the workflow list. [WorkflowSort.Custom] keeps the stored order; ties of the
 * other keys fall back to the name. [names] compares names by the rules of the app language.
 */
fun sortWorkflows(
    list: List<Workflow>,
    sort: WorkflowSort,
    descending: Boolean,
    names: Comparator<String>,
): List<Workflow> {
    val byName = compareBy(names) { w: Workflow -> w.name }
    val comparator: Comparator<Workflow>? = when (sort)
    {
        WorkflowSort.Custom -> null
        WorkflowSort.Name -> byName
        // "All devices" (null) after the device-specific ones
        WorkflowSort.Device -> compareBy<Workflow> { it.model?.ordinal ?: Int.MAX_VALUE }.then(byName)
        WorkflowSort.Duration -> compareBy<Workflow> { it.fixedDurationSec }.then(byName)
        // Most recent / most used first in the default (ascending arrow) direction; never used last
        WorkflowSort.Recent -> compareByDescending<Workflow> { it.lastRunAt ?: Long.MIN_VALUE }.then(byName)
        WorkflowSort.Usage -> compareByDescending<Workflow> { it.runCount }.then(byName)
    }
    val sorted = if (comparator == null) list else list.sortedWith(comparator)
    return if (descending) sorted.reversed() else sorted
}
