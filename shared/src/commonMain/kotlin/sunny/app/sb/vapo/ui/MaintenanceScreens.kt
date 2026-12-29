package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import sunny.app.sb.vapo.app.MaintenanceStatus
import sunny.app.sb.vapo.app.maintenanceOf
import sunny.app.sb.vapo.app.missingSuggestions
import sunny.app.sb.vapo.app.newMaintenanceId
import sunny.app.sb.vapo.app.suggestedMaintenance
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.currentTimeMillis

/** The session history, for the maintenance counts; null = no history on this platform. */
val LocalSessions = staticCompositionLocalOf<SessionRepository?> { null }

/**
 * The maintenance status of the device at [address] (empty when off or without history). Day
 * counts use the time of the composition, which is updated by every history or settings change.
 */
@Composable
fun maintenanceStatus(address: String, settings: AppSettings): List<MaintenanceStatus> {
    val sessions = LocalSessions.current ?: return emptyList()
    val summaries by sessions.summaries.collectAsState()
    return maintenanceOf(settings.maintenance[address].orEmpty(), summaries, address, currentTimeMillis())
}

/** Updates the tasks of [address] with [block]. */
private fun AppSettings.withTasks(address: String, block: (List<MaintenanceTask>) -> List<MaintenanceTask>) =
    copy(maintenance = maintenance + (address to block(maintenance[address].orEmpty())))

/** Marks [task] of [address] as done now: its count starts again. */
fun AppSettings.maintenanceDone(address: String, task: MaintenanceTask, now: Long = currentTimeMillis()) =
    withTasks(address) { list -> list.map { if (it.id == task.id) it.copy(doneAt = now) else it } }

/** Takes back that [task] of [address] was marked as done at [doneAt]; not when it was changed or done again since. */
fun AppSettings.maintenanceUndone(address: String, task: MaintenanceTask, doneAt: Long) =
    withTasks(address) { list -> list.map { if (it.id == task.id && it.doneAt == doneAt) it.copy(doneAt = task.doneAt) else it } }

/** Marks a task as done and offers to undo it: one tap on the check mark ends a count of weeks. */
@Composable
@ReadOnlyComposable
private fun markMaintenanceDone(onUpdate: ((AppSettings) -> AppSettings) -> Unit): (address: String, task: MaintenanceTask) -> Unit {
    val s = strings
    val offerUndo = LocalUndoOffer.current
    return { address, task ->
        val at = currentTimeMillis()
        onUpdate { it.maintenanceDone(address, task, at) }
        offerUndo(s.maintenanceMarkedDone(task.name)) { onUpdate { it.maintenanceUndone(address, task, at) } }
    }
}

/**
 * The one switch for maintenance reminders (it applies to all devices). The first switch-on brings
 * the suggestions for every listed device that has no tasks yet.
 */
@Composable
fun MaintenanceSwitch(devices: List<sunny.app.sb.vapo.settings.KnownDevice>, settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    LocalSessions.current ?: return
    val s = strings
    SwitchRow(s.maintenanceSwitch, settings.maintenanceReminders, { on ->
        onUpdate { start ->
            val seeded = if (!on) start else devices.fold(start) { st, known ->
                if (st.maintenance[known.address].isNullOrEmpty())
                    st.withTasks(known.address) { suggestedMaintenance(known.model, s, currentTimeMillis()) }
                else st
            }
            seeded.copy(maintenanceReminders = on)
        }
    }, s.maintenanceHint)
}

/**
 * The maintenance card of one device on the "Reminders and maintenance" settings page: the tasks
 * of this device with their progress, "done", edit and remove, "+ task" and suggestions. Shown only
 * while the reminders are on ([MaintenanceSwitch]).
 *
 * @param title heading of the card, e.g. "Maintenance · Volcano"
 */
@Composable
fun MaintenanceCard(
    address: String,
    model: DeviceModel,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    title: String = strings.maintenanceTitle,
) {
    LocalSessions.current ?: return
    if (!settings.maintenanceReminders)
        return
    val s = strings
    var editing by rememberSaveable(stateSaver = TaskSaver) { mutableStateOf<MaintenanceTask?>(null) }
    val markDone = markMaintenanceDone(onUpdate)
    val status = maintenanceStatus(address, settings)
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            status.forEachIndexed { i, st ->
                if (i > 0)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(st.task.name, color = if (st.due) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        Text(
                            s.maintenanceProgress(st.task.unit, st.usedText, st.task.every),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconAction(VapoIcons.Edit, s.maintenanceEdit, { editing = st.task }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconAction(VapoIcons.Check, s.maintenanceDone, { markDone(address, st.task) })
                }
                LinearProgressIndicator(
                    progress = { st.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (st.due) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    editing = MaintenanceTask(newMaintenanceId(), "", 10, doneAt = currentTimeMillis())
                }) { Text(s.maintenanceAdd) }
                // Offered while a suggestion is missing, e.g. the filter water for older task lists
                val tasks = settings.maintenance[address].orEmpty()
                if (missingSuggestions(tasks, model, s, 0).isNotEmpty())
                    TextButton(onClick = {
                        onUpdate { it.withTasks(address) { list -> list + missingSuggestions(list, model, s, currentTimeMillis()) } }
                    }) {
                        Text(s.maintenanceSuggest)
                    }
            }
        }
    }
    editing?.let { task ->
        TaskDialog(
            task,
            onSave = { changed ->
                onUpdate {
                    it.withTasks(address) { list ->
                        if (list.any { t -> t.id == changed.id }) list.map { t -> if (t.id == changed.id) changed else t } else list + changed
                    }
                }
                editing = null
            },
            onDelete = { onUpdate { it.withTasks(address) { list -> list.filterNot { t -> t.id == task.id } } }; editing = null },
            onDismiss = { editing = null },
        )
    }
}

/** The task in the open dialog for `rememberSaveable`; null = no dialog. */
private val TaskSaver = Saver<MaintenanceTask?, String>(
    save = { task -> task?.let { VapoJson.encodeToString(MaintenanceTask.serializer(), it) } },
    restore = { VapoJson.decodeFromString(MaintenanceTask.serializer(), it) },
)

/** Sensible interval limits per unit: up to 500 heating hours, a year of days, 100 sessions. */
private fun unitRange(unit: MaintenanceUnit): IntRange = when (unit) {
    MaintenanceUnit.HeatingHours -> 1..500
    MaintenanceUnit.Days -> 1..365
    MaintenanceUnit.Sessions -> 1..100
}

/** The big stepper step per unit: 10 hours, a week, 5 sessions. */
private fun unitBigStep(unit: MaintenanceUnit): Int = when (unit) {
    MaintenanceUnit.HeatingHours -> 10
    MaintenanceUnit.Days -> 7
    MaintenanceUnit.Sessions -> 5
}

/** Name, unit and interval of a task; "remove" for an existing one. */
@Composable
private fun TaskDialog(task: MaintenanceTask, onSave: (MaintenanceTask) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val s = strings
    var name by rememberSaveable { mutableStateOf(task.name) }
    var every by rememberSaveable { mutableStateOf(task.every) }
    var unit by rememberSaveable { mutableStateOf(task.unit) }
    /** Count the whole history (e.g. it was not done for a long time) instead of from the last "done". */
    var fromStart by rememberSaveable { mutableStateOf(task.doneAt == 0L) }
    val changed = name != task.name || every != task.every || unit != task.unit || fromStart != (task.doneAt == 0L)
    AppDialog(
        onDismissRequest = onDismiss,
        // A tap beside the dialog must not throw away what was typed
        properties = DialogProperties(dismissOnClickOutside = !changed),
        title = { Text(if (task.name.isEmpty()) s.maintenanceNew else s.maintenanceEdit) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(s.maintenanceName) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(s.maintenanceCountBy)
                ChoiceGroup(MaintenanceUnit.entries.map { it to s.maintenanceUnit(it) }, unit, { unit = it; every = every.coerceIn(unitRange(it)) })
                LabeledStepper(s.maintenanceEvery(unit), every, { every = it }, unitRange(unit), s.maintenanceUnitShort(unit), step = 1, bigStep = unitBigStep(unit))
                CheckboxRow(s.maintenanceFromStart, fromStart, { fromStart = it })
                if (task.name.isNotEmpty())
                    TextButton(onClick = onDelete) { IconLabel(VapoIcons.Delete, s.delete, tint = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(
                    task.copy(
                        name = name.ifBlank { s.maintenanceTitle },
                        every = every.coerceIn(unitRange(unit)),
                        unit = unit,
                        doneAt = if (fromStart) 0L else task.doneAt.takeIf { it > 0 } ?: currentTimeMillis(),
                    ),
                ) }) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/** Due maintenance on the control page: one line per due task with "done". */
@Composable
fun MaintenanceDueCard(address: String, settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit) {
    if (!settings.maintenanceReminders)
        return
    val s = strings
    val markDone = markMaintenanceDone(onUpdate)
    val due = maintenanceStatus(address, settings).filter { it.due }
    if (due.isEmpty())
        return
    val warn = VapoTheme.status.warn
    Card(Modifier.behindTour().fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = warn.container, contentColor = warn.onContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            due.forEach { st ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.maintenanceDue(st.task.name), style = MaterialTheme.typography.titleSmall)
                        Text(s.maintenanceDueText(st.task.unit, st.usedText), style = MaterialTheme.typography.bodySmall)
                    }
                    FilledTonalButton(onClick = { markDone(address, st.task) }) {
                        IconLabel(VapoIcons.Check, s.maintenanceDone)
                    }
                }
            }
        }
    }
}
