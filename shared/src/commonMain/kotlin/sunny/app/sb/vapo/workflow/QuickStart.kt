package sunny.app.sb.vapo.workflow

/*
 * Which workflow the quick ways to start offer: the start button in the gap of the dial
 * (inbox/vapo-app#52) and the launcher shortcuts on the app icon (#53). Pure functions, so the
 * choice is testable without a UI.
 */

/**
 * The workflow the start button in the dial offers, from the [compatible] workflows of the device
 * (in the order of the own list): the last used one (like the "again" view), without any history
 * the first favorite, otherwise the first one. Null when there is none.
 */
fun ringStartChoice(compatible: List<Workflow>): Workflow? =
    compatible.filter { it.lastRunAt != null }.maxByOrNull { it.lastRunAt ?: 0L }
        ?: compatible.firstOrNull { it.favorite }
        ?: compatible.firstOrNull()

/**
 * The other favorites in the menu of the dial's start button: every favorite of [compatible] except
 * [chosen], in the order of the own list.
 */
fun ringStartOthers(compatible: List<Workflow>, chosen: Workflow): List<Workflow> =
    compatible.filter { it.favorite && it.id != chosen.id }

/**
 * Order of the workflows in the launcher shortcuts (#53): favorites first, then the most recently
 * used, never used ones last; equal ones keep the order of the own list (stable sort). Before #53 the
 * shortcuts took the first workflows of the list, so the most used favorite could be missing.
 */
fun shortcutOrder(workflows: List<Workflow>): List<Workflow> =
    workflows.sortedWith(
        compareByDescending<Workflow> { it.favorite }
            .thenByDescending { it.lastRunAt ?: Long.MIN_VALUE },
    )

/**
 * A shorter name for narrow places like the dial's start button: a leading word that only repeats
 * the device ("Volcano Bong Instant" on a "Volcano Hybrid" → "Bong Instant"). [modelName] is the
 * device's display name; its first word is compared without case. The name stays whole when nothing
 * would be left.
 */
fun shortWorkflowName(name: String, modelName: String): String {
    val prefix = modelName.trim().substringBefore(' ')
    if (prefix.isEmpty())
        return name
    val trimmed = name.trim()
    if (!trimmed.startsWith("$prefix ", ignoreCase = true))
        return name
    val rest = trimmed.substring(prefix.length).trim()
    return rest.ifEmpty { name }
}
