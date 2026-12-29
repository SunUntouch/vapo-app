package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import sunny.app.sb.vapo.ui.tour.LocalTourCoveredBottom
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import sunny.app.sb.vapo.ui.tour.LocalTourTargets
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.workflow.IncompatibilityReason
import sunny.app.sb.vapo.workflow.incompatibilityReasons
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.offerImport
import sunny.app.sb.vapo.app.startRecording
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.nameComparator
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.WorkflowListView
import sunny.app.sb.vapo.settings.WorkflowSort
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.sortWorkflows
import sunny.app.sb.vapo.workflow.withBalloons

/**
 * Everything a workflow entry can do; built once per screen and passed to the views.
 *
 * Deliberate exception to detekt's LongParameterList (inbox/vapo-app#83, #107): this class already is
 * the parameter object that keeps the long list away from every composable. Splitting it into
 * sub-groups (run / edit / order) would only add a second level to every call site
 * (`actions.run.start(w)`) and one more place to build, without making any function shorter.
 */
@Suppress("LongParameterList") // deliberate exception, see KDoc (inbox/vapo-app#83)
private class WorkflowActions(
    val canRun: (Workflow) -> Boolean,
    /** Why the workflow cannot run on the connected device; null = it fits (or no device). */
    val reason: (Workflow) -> String?,
    val run: (Workflow) -> Unit,
    /** Starts once with the opposite "heater off at the end" (the stored workflow stays as it is). */
    val runOther: (Workflow) -> Unit,
    /** Starts once with n balloons and the workflow's own "heater off at the end" (#44). */
    val runBalloons: (Workflow, Int) -> Unit,
    val edit: (Workflow) -> Unit,
    val view: (Workflow) -> Unit,
    val copy: (Workflow) -> Unit,
    val delete: (Workflow) -> Unit,
    val favorite: (Workflow, Boolean) -> Unit,
    val lock: (Workflow, sunny.app.sb.vapo.workflow.WorkflowLock) -> Unit,
    /** Share, copy as text, QR code and save for one workflow (⋮ menu entries). */
    val transfer: (Workflow) -> List<MenuEntry>,
    /** Own order only: swap with the visible neighbour (null = not possible). */
    val moveUp: (Workflow) -> (() -> Unit)?,
    val moveDown: (Workflow) -> (() -> Unit)?,
)

/**
 * One row of the list. Portrait shows them in a column, landscape in two columns, both built from
 * the same entries ([listEntries]), so the two layouts cannot drift apart.
 *
 * @property key stable key for the lazy list; workflows use their id (reordering needs that).
 * @property fullWidth spans both columns in landscape.
 */
private sealed class ListEntry(val key: Any, val fullWidth: Boolean) {
    /** Filter and sort chips. */
    data object Chips : ListEntry(0, true)

    /** "Nothing fits / nothing found". */
    data class Message(val text: String, val icon: ImageVector) : ListEntry(1, true)

    /** Head of a device group (grouped view). */
    data class Group(val model: DeviceModel?, val count: Int) : ListEntry("group_" + (model?.name ?: "all"), true)

    /** Head of the folded section with the workflows for other devices. */
    data class Others(val count: Int, val open: Boolean) : ListEntry(2, true)

    /** A workflow; [main] = in the list itself (can be reordered), not in the other devices' section. */
    data class Item(val workflow: Workflow, val main: Boolean) : ListEntry(workflow.id, false)
}

/** Builds the rows of the list for [view]; [others] are the workflows that do not fit. */
private fun listEntries(
    view: WorkflowListView,
    list: List<Workflow>,
    others: List<Workflow>,
    connected: DeviceModel?,
    othersOpen: Boolean,
    message: ListEntry.Message?,
): List<ListEntry> = buildList {
    add(ListEntry.Chips)
    message?.let { add(it) }
    if (view == WorkflowListView.Grouped) {
        // The connected device first, then "all devices", then the other devices
        val groups = list.groupBy { it.model }
        val order = listOfNotNull(connected) + listOf<DeviceModel?>(null) + DeviceModel.entries.filter { it != connected }
        order.filter { groups.containsKey(it) }.forEach { model ->
            val entries = groups.getValue(model)
            add(ListEntry.Group(model, entries.size))
            if (foldedGroups[model?.name ?: "all"] != true)
                entries.forEach { add(ListEntry.Item(it, main = true)) }
        }
    } else
        list.forEach { add(ListEntry.Item(it, main = true)) }
    if (others.isNotEmpty()) {
        add(ListEntry.Others(others.size, othersOpen))
        if (othersOpen)
            others.forEach { add(ListEntry.Item(it, main = false)) }
    }
}

/**
 * The workflows tab: title with search and a menu (views, import, export), chips to filter and
 * sort, then the list in one of three looks ([WorkflowListView]): cards with a step bar, a compact
 * list with a detail page, or grouped by device. Workflows that do not fit the connected device are
 * folded below the list with the reason. In landscape the entries stand in two columns.
 * Delete by swiping or from the menu, always with "undo"; locked workflows are spared.
 *
 * @param viewing id of the workflow shown on the detail page (null = list).
 */
@Composable
fun WorkflowListScreen(
    controller: VapoController,
    repo: WorkflowRepository,
    settingsRepo: SettingsRepository,
    onEdit: (String) -> Unit,
    onNew: () -> Unit,
    viewing: String? = null,
    onView: (String?) -> Unit = {},
    /** Platform file/share/QR actions; null = not available (only the clipboard works). */
    transfer: WorkflowTransfer? = null,
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var qrFor by remember { mutableStateOf<Workflow?>(null) }
    val s = strings
    val all by repo.workflows.collectAsState()
    val settings by settingsRepo.settings.collectAsState()
    val active by controller.activeDevice.collectAsState()
    val device = active
    val conn = device?.connectionState?.collectAsState()?.value
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var othersOpen by rememberSaveable { mutableStateOf(false) }

    // Search and sort, then split off what does not fit the connected device (only with the filter)
    val sort = settings.workflowSort
    val descending = settings.workflowSortDescending
    val filtering = settings.workflowFoldOthers && device != null
    val names = remember(s) { nameComparator(if (s === De) "de" else "en") }
    val q = query.trim()
    val found = sortWorkflows(all.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }, sort, descending, names)
    val (list, others) =
        // An unknown step has nothing to do with the device: such a workflow stays where it was, with its reason
        if (filtering && device != null) found.partition { it.isCompatibleWith(device) || it.hasUnknownStep && (it.model == null || it.model == device.model) }
        else found to emptyList()

    /** Deletes with an "undo" snackbar; a protected workflow only gets a hint. */
    fun deleteWithUndo(w: Workflow) {
        if (!repo.deleteUndoable(w.id))
            scope.launch { snackbar.showSnackbar(s.deleteProtected) }
    }
    UndoDeletion(
        repo.undoable, snackbar,
        deletedAt = { it.offeredSince },
        message = { s.deleted(it.workflow.name) },
        restore = { repo.restore(it, s.copySuffix) },
        forget = repo::forget,
    )

    /** The visible neighbour [step] places away in the own order, or null. */
    fun neighbour(w: Workflow, step: Int): Workflow? {
        val i = list.indexOf(w)
        return if (i < 0 || sort != WorkflowSort.Custom) null else list.getOrNull(i + step)
    }

    val usage = LocalUsage.current
    val actions = WorkflowActions(
        canRun = { w -> device != null && conn == ConnectionState.Connected && w.isCompatibleWith(device) },
        reason = { w -> device?.let { w.reasonText(it, s) } },
        run = { w -> usage?.action("workflow.start.list"); controller.startWorkflow(w) },
        runOther = { w -> usage?.action("workflow.start.list-other"); controller.startWorkflow(w.copy(heaterOffAtEnd = !w.heaterOffAtEnd)) },
        runBalloons = { w, n ->
            // A one-off copy: never stored, same id, so the list shows the workflow as running
            w.withBalloons(n, s.changeBalloonHint)?.let { usage?.action("workflow.start.balloons"); controller.startWorkflow(it) }
        },
        edit = { w ->
            if (w.canEdit) onEdit(w.id)
            else scope.launch { snackbar.showSnackbar(s.lockedHint) }
        },
        view = { w -> onView(w.id) },
        copy = { w -> repo.duplicate(w.id, s.copySuffix) },
        delete = ::deleteWithUndo,
        favorite = { w, on -> repo.setFavorite(w.id, on) },
        lock = { w, lock -> repo.setLock(w.id, lock) },
        transfer = { w ->
            listOfNotNull(
                transfer?.takeIf { it.canShare }?.let { t -> MenuEntry(VapoIcons.Share, s.shareWorkflow) { t.share(WorkflowExchange.fileName(listOf(w)), WorkflowExchange.toFile(listOf(w))) } },
                MenuEntry(VapoIcons.ContentCopy, s.copyAsText) {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(WorkflowExchange.toCompact(listOf(w))))
                    controller.report(sunny.app.sb.vapo.app.AppMessage.CopiedToClipboard)
                },
                MenuEntry(VapoIcons.QrCode, s.showQr) { qrFor = w },
                transfer?.let { t -> MenuEntry(VapoIcons.Save, s.saveAsFile) { t.save(WorkflowExchange.fileName(listOf(w)), WorkflowExchange.toFile(listOf(w))) } },
            )
        },
        moveUp = { w -> neighbour(w, -1)?.let { above -> { repo.swap(w.id, above.id) } } },
        moveDown = { w -> neighbour(w, 1)?.let { below -> { repo.swap(w.id, below.id) } } },
    )

    val wide = isWideLayout()
    // Height of the floating button column (record + new workflow, with its outer padding), measured:
    // one button or two, a taller "new workflow" at a big font. The list keeps that much room below its
    // last entry and the snackbar floats above it (#60: a fixed 88 dp only fitted "new workflow" alone,
    // so the record dot covered the start arrow of the last workflow)
    var buttonsHeightPx by remember { mutableIntStateOf(0) }
    val buttonsHeight = with(LocalDensity.current) { buttonsHeightPx.toDp() }
    val listBottomRoom = maxOf(LIST_BOTTOM_ROOM, buttonsHeight)
    Box(Modifier.fillMaxSize()) {
        val shown = all.firstOrNull { it.id == viewing }
        if (shown != null) {
            WorkflowDetail(shown, actions, onBack = { onView(null) })
        } else {
            Column(Modifier.fillMaxSize()) {
                VapoTopBar(s.workflows) {
                    IconAction(VapoIcons.Search, s.search, { searching = !searching; if (!searching) query = "" }, tint = MaterialTheme.colorScheme.onSurface)
                    ListMenu(
                        view = settings.workflowListView,
                        onView = { v -> settingsRepo.update { it.copy(workflowListView = v) } },
                        all = all,
                        transfer = transfer,
                        onPaste = { clipboard.getText()?.text?.let { controller.offerImport(it) } ?: controller.offerImport("") },
                    )
                }
                Column(Modifier.padding(horizontal = Spacing.screenEdge)) {
                    Text(
                        if (device == null) s.connectToStart else s.connectedTo(settings.deviceLabel(device.address, device.model, s)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (searching)
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text(s.search) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = Spacing.s),
                        )
                }
                if (all.isEmpty())
                    EmptyState(VapoIcons.ViewList, s.noWorkflowsYet, action = StateAction(s.newWorkflow, onNew))
                else {
                    val message = when {
                        list.isNotEmpty() -> null
                        q.isNotEmpty() && others.isEmpty() -> ListEntry.Message(s.noSearchResults, VapoIcons.Search)
                        filtering -> ListEntry.Message(s.noWorkflowsMatch, VapoIcons.ViewList)
                        else -> null
                    }
                    val entries = listEntries(settings.workflowListView, list, others, device?.model, othersOpen, message)
                    val row: @Composable (ListEntry, Modifier) -> Unit = { entry, modifier ->
                        Box(modifier) {
                            when (entry) {
                                ListEntry.Chips -> ChipRow(
                                    sort = SortChoice(sort, descending),
                                    onSort = { choice -> settingsRepo.update { it.copy(workflowSort = choice.key, workflowSortDescending = choice.descending) } },
                                    device = device?.model,
                                    onlyMatching = settings.workflowFoldOthers,
                                    onOnlyMatching = { on -> settingsRepo.update { it.copy(workflowFoldOthers = on) } },
                                )
                                is ListEntry.Message -> EmptyState(entry.icon, entry.text)
                                is ListEntry.Group -> GroupHeader(entry.model, entry.model == device?.model && device != null, entry.count)
                                is ListEntry.Others -> OthersHeader(entry.count, entry.open, device?.model) { othersOpen = !othersOpen }
                                is ListEntry.Item -> SwipeToDelete(entry.workflow, actions) {
                                    when (settings.workflowListView) {
                                        WorkflowListView.Cards -> WorkflowCard(entry.workflow, actions)
                                        WorkflowListView.Compact -> CompactRow(entry.workflow, actions, withMenu = false)
                                        WorkflowListView.Grouped -> CompactRow(entry.workflow, actions, withMenu = true)
                                    }
                                }
                            }
                        }
                    }
                    // The tour points at the start button of one workflow: a lazy list has no button for an
                    // entry off screen, so the list scrolls there itself (the mark then fine-tunes). Again
                    // once the floating buttons are measured: the first scroll ran with the smaller room
                    // below the list, the last entry then stayed under the record button (#60)
                    val tourFocus = LocalTourTargets.current?.focused
                    val tourIndex = tourFocus?.let { focus ->
                        entries.indexOfFirst { it is ListEntry.Item && TutorialTargets.workflowRun(it.workflow.id) == focus }
                    }?.takeIf { it >= 0 }
                    // Room below the last entry, so neither the buttons nor a message cover its Start
                    val padding = PaddingValues(start = Spacing.screenEdge, end = Spacing.screenEdge, top = Spacing.s, bottom = listBottomRoom)
                    // A tour mark in the list scrolls above the floating buttons, not under them
                    CompositionLocalProvider(LocalTourCoveredBottom provides buttonsHeight) {
                        if (wide) {
                            val gridState = rememberLazyGridState()
                            LaunchedEffect(tourIndex, listBottomRoom) { tourIndex?.let { gridState.animateScrollToItem(it) } }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                state = gridState,
                                contentPadding = padding,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                                verticalArrangement = Arrangement.spacedBy(Spacing.s),
                            ) {
                                gridItems(
                                    entries,
                                    key = { it.key },
                                    span = { GridItemSpan(if (it.fullWidth) maxLineSpan else 1) },
                                ) { row(it, Modifier) }
                            }
                        } else {
                            // Long press + drag reorders in the own order (cards and compact view)
                            val listState = rememberLazyListState()
                            LaunchedEffect(tourIndex, listBottomRoom) { tourIndex?.let { listState.animateScrollToItem(it) } }
                            val reorder = rememberReorderState(listState) { a, b -> repo.swap(a, b) }
                            reorder.canSwapWith = { id -> list.any { it.id == id } }
                            val canReorder = sort == WorkflowSort.Custom && settings.workflowListView != WorkflowListView.Grouped
                            LazyColumn(
                                state = listState,
                                verticalArrangement = Arrangement.spacedBy(Spacing.s),
                                contentPadding = padding,
                            ) {
                                items(entries, key = { it.key }) { entry ->
                                    val movable = entry is ListEntry.Item && entry.main
                                    row(
                                        entry,
                                        Modifier
                                            .then(if (movable) Modifier.reorderable(reorder, entry.key as String, canReorder) else Modifier)
                                            .then(if (reorder.draggedKey == entry.key) Modifier else Modifier.animateItem()),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // "Record your session" above "new workflow" (#58): the control page has it only in the
            // menu of the ring's start button, which is missing without a fitting workflow
            val recording = controller.recorder.state.collectAsState().value is sunny.app.sb.vapo.workflow.RecorderState.Recording
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    // Measured with the padding: the list room and the snackbar lift follow it
                    .onSizeChanged { buttonsHeightPx = it.height }
                    .padding(Spacing.l),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                if (conn == ConnectionState.Connected && !recording)
                    RecordButton(wide) { usage?.action("workflow.record.start.list"); controller.startRecording() }
                NewWorkflowButton(wide, onNew, Modifier.behindTour().tourTarget(TutorialTargets.NEW_WORKFLOW))
            }
        }
        // The message can be swiped away (and has ✕), so it never blocks the last entry for long
        qrFor?.let { QrDialog(it, onDismiss = { qrFor = null }) }
        // Above the top button: the column's height without its top padding (72 dp with "new workflow" alone)
        val snackbarLift = maxOf(SNACKBAR_LIFT, buttonsHeight - Spacing.l)
        SnackbarHost(snackbar, Modifier.behindTour().align(Alignment.BottomCenter).padding(bottom = if (shown == null) snackbarLift else 0.dp)) { data ->
            val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { data.dismiss(); true })
            SwipeToDismissBox(state = dismiss, backgroundContent = {}) { Snackbar(data, Modifier.padding(Spacing.s)) }
        }
    }
}

/** Least room below the list and least snackbar lift, used until the floating buttons are measured. */
private val LIST_BOTTOM_ROOM = 88.dp
private val SNACKBAR_LIFT = 72.dp
private val CARD_PADDING = 14.dp

/** Why this workflow cannot run on [device], as a sentence part; null = it fits. */
private fun Workflow.reasonText(device: Vaporizer, s: Strings): String? =
    incompatibilityReasons(device.model, device.capabilities)
        .map { reason ->
            when (reason) {
                is IncompatibilityReason.MissingCapability -> when (reason.capability) {
                    Capability.Pump -> s.needsPump(s.shortModelName(device.model))
                    Capability.BoostModes -> s.needsBoost
                    Capability.Battery -> s.capability(reason.capability)
                }
                IncompatibilityReason.UnknownStep -> s.hasUnknownStep
                is IncompatibilityReason.OtherModel -> s.madeFor(s.shortModelName(reason.needed))
            }
        }
        .joinToString(", ")
        .ifEmpty { null }

/** The menu of the page: the three views, then import and export. */
@Composable
private fun ListMenu(
    view: WorkflowListView,
    onView: (WorkflowListView) -> Unit,
    all: List<Workflow>,
    transfer: WorkflowTransfer?,
    onPaste: () -> Unit,
) {
    val s = strings
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(VapoIcons.MoreVert, s.more, { open = true }, tint = MaterialTheme.colorScheme.onSurface)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(s.views, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs))
            listOf(WorkflowListView.Cards to s.viewCards, WorkflowListView.Compact to s.viewCompact, WorkflowListView.Grouped to s.viewGrouped)
                .forEach { (value, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        trailingIcon = if (value == view) ({ VIcon(VapoIcons.Check) }) else null,
                        onClick = { onView(value); open = false },
                    )
                }
            HorizontalDivider()
            TransferMenuItems(all, transfer, onPaste) { open = false }
        }
    }
}

/** The device filter and the sort keys in one wrapping row. */
@Composable
private fun ChipRow(
    sort: SortChoice<WorkflowSort>,
    onSort: (SortChoice<WorkflowSort>) -> Unit,
    device: DeviceModel?,
    onlyMatching: Boolean,
    onOnlyMatching: (Boolean) -> Unit,
) {
    val s = strings
    SortChipRow(
        listOf(
            WorkflowSort.Custom to s.sortCustom,
            WorkflowSort.Recent to s.sortRecent,
            WorkflowSort.Usage to s.sortUsage,
            WorkflowSort.Name to s.sortName,
            WorkflowSort.Device to s.sortDevice,
            WorkflowSort.Duration to s.sortDuration,
        ),
        sort,
        onSort,
        leading = {
            val selected = onlyMatching && device != null
            FilterChip(
                selected = selected,
                enabled = device != null,
                onClick = { onOnlyMatching(!onlyMatching) },
                modifier = Modifier.behindTour(),
                label = { Text(device?.let { s.onlyMatchingFor(s.shortModelName(it)) } ?: s.onlyMatching) },
                leadingIcon = if (selected) ({ VIcon(VapoIcons.Check, size = Spacing.l) }) else null,
                shape = RoundedCornerShape(VapoTheme.shapes.small),
            )
        },
    )
}

/**
 * "Record your session" as a floating button with the red record dot (#58), as big as "new workflow"
 * and labelled "Record" (#60 phone test: the small grey dot alone was easy to overlook). Tonal, so it
 * does not compete with the primary "new workflow"; only the dot in landscape, like that button.
 */
@Composable
private fun RecordButton(iconOnly: Boolean, onClick: () -> Unit) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(VapoTheme.shapes.large)
    if (iconOnly)
        FloatingActionButton(onClick, Modifier.behindTour(), shape = shape, containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer) {
            VIcon(VapoIcons.FiberManualRecordFilled, s.recordButton, size = Spacing.xl, tint = colors.error)
        }
    else
        ExtendedFloatingActionButton(
            onClick,
            Modifier.behindTour(),
            shape = shape,
            containerColor = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer,
        ) {
            // TalkBack reads the longer description once, not also the short label
            VIcon(VapoIcons.FiberManualRecordFilled, s.recordButton, size = Spacing.xl, tint = colors.error)
            Spacer(Modifier.width(Spacing.s))
            Text(s.recordShort, Modifier.clearAndSetSemantics { })
        }
}

/** "New workflow", floating at the bottom right; only the icon in landscape. */
@Composable
private fun NewWorkflowButton(iconOnly: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(VapoTheme.shapes.large)
    if (iconOnly)
        FloatingActionButton(onClick, modifier, shape = shape, containerColor = colors.primary, contentColor = colors.onPrimary) {
            VIcon(VapoIcons.Add, s.newWorkflow, size = Spacing.xl)
        }
    else
        ExtendedFloatingActionButton(onClick, modifier, shape = shape, containerColor = colors.primary, contentColor = colors.onPrimary) {
            VIcon(VapoIcons.Add, size = Spacing.xl)
            Spacer(Modifier.width(Spacing.s))
            Text(s.newWorkflow)
        }
}

/** Head of the folded section with the workflows that do not fit the connected device. */
@Composable
private fun OthersHeader(count: Int, open: Boolean, device: DeviceModel?, onToggle: () -> Unit) {
    val s = strings
    Card(
        Modifier.behindTour().fillMaxWidth().foldable(open, onToggle),
        shape = RoundedCornerShape(VapoTheme.shapes.large),
        colors = vapoCardColors(),
    ) {
        Row(Modifier.padding(CARD_PADDING), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.forOtherDevices(count), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (device != null)
                    Text(s.forOtherDevicesHint(s.shortModelName(device)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            VIcon(if (open) VapoIcons.ExpandMore else VapoIcons.ChevronRight)
        }
    }
}

/** "Doesn't fit: …" with a warning sign, below a workflow that cannot run on the connected device. */
@Composable
private fun ReasonLine(reason: String, modifier: Modifier = Modifier) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        VIcon(VapoIcons.Warning, size = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(strings.doesNotFit(reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/**
 * Slightly fades the content of a workflow that does not fit. Never the card itself: a see-through
 * card would show the red swipe-to-delete background behind it.
 */
private fun Modifier.fadedUnless(fits: Boolean) = if (fits) this else alpha(0.9f)

/** Swipe to the left deletes (with undo); a protected workflow snaps back. */
@Composable
private fun SwipeToDelete(w: Workflow, actions: WorkflowActions, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            // Always snap back: deleting removes the entry anyway, and a kept "dismissed" state would
            // come back red after "undo" (the state is saved per entry key)
            if (value == SwipeToDismissBoxValue.EndToStart)
                actions.delete(w)
            false
        },
    )
    val shape = RoundedCornerShape(VapoTheme.shapes.large)
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer, shape).padding(horizontal = Spacing.xl),
                contentAlignment = Alignment.CenterEnd,
            ) { VIcon(if (w.canDelete) VapoIcons.Delete else VapoIcons.Shield, size = 26.dp, tint = MaterialTheme.colorScheme.onErrorContainer) }
        },
    ) { content() }
}

/**
 * Card view: star, name, lock and menu on top, then the facts, the step bar and the temperature
 * tags with the start button. A workflow that does not fit has no start button but the reason.
 */
@Composable
private fun WorkflowCard(w: Workflow, actions: WorkflowActions) {
    val s = strings
    val reason = actions.reason(w)
    Card(
        Modifier.behindTour().fillMaxWidth().clickable { actions.edit(w) },
        shape = RoundedCornerShape(VapoTheme.shapes.large),
        colors = vapoCardColors(),
    ) {
        Column(Modifier.fadedUnless(reason == null).padding(bottom = CARD_PADDING)) {
            Row(Modifier.padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                FavoriteButton(w) { actions.favorite(w, it) }
                Text(w.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                LockButton(w.lock) { actions.lock(w, it) }
                WorkflowMenu(
                    w, { actions.edit(w) }, { actions.copy(w) }, { actions.delete(w) }, actions.moveUp(w), actions.moveDown(w),
                    onRunOther = if (reason == null) ({ actions.runOther(w) }) else null,
                    runOtherEnabled = actions.canRun(w),
                    extra = actions.transfer(w),
                )
            }
            Column(Modifier.padding(horizontal = CARD_PADDING), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(w.metaLine(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SequenceBar(w)
                TagsAndStart(w, actions, fits = reason == null)
                if (reason != null)
                    ReasonLine(reason)
            }
        }
    }
}

/**
 * Last line of a card: the temperature tags and the start button (none if the workflow does not
 * fit). With a large font the button gets its own line, so the tags are not cut off.
 */
@Composable
private fun TagsAndStart(w: Workflow, actions: WorkflowActions, fits: Boolean) {
    val start: @Composable () -> Unit = {
        if (fits)
            Box(Modifier.tourTarget(TutorialTargets.workflowRun(w.id))) {
                WorkflowStartButton(w, actions.canRun(w), { actions.run(w) }, { actions.runOther(w) }, onStartWithBalloons = { actions.runBalloons(w, it) })
            }
    }
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        StageChips(w, LocalTempUnit.current, Modifier.fillMaxWidth())
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { start() }
    } else
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The tags scroll inside the room left of the button, so Start keeps its size
            StageChips(w, LocalTempUnit.current, Modifier.weight(1f).padding(end = Spacing.s))
            start()
        }
}

/** One-line entry: star, name with facts, start (or the reason); a tap opens the detail page. */
@Composable
private fun CompactRow(w: Workflow, actions: WorkflowActions, withMenu: Boolean) {
    val s = strings
    val reason = actions.reason(w)
    Card(
        Modifier.behindTour().fillMaxWidth().clickable { actions.view(w) },
        shape = RoundedCornerShape(VapoTheme.shapes.large),
        colors = vapoCardColors(),
    ) {
        Row(Modifier.fadedUnless(reason == null).padding(end = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            FavoriteButton(w) { actions.favorite(w, it) }
            Column(Modifier.weight(1f).padding(vertical = Spacing.s)) {
                Text(w.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(w.metaLine(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (reason != null)
                    ReasonLine(reason)
            }
            if (w.lock != sunny.app.sb.vapo.workflow.WorkflowLock.None)
                LockButton(w.lock) { actions.lock(w, it) }
            if (reason == null)
                Box(Modifier.tourTarget(TutorialTargets.workflowRun(w.id))) {
                    // Start and its menu are two buttons with a target of their own: next to the arrow nothing starts to heat
                    WorkflowStartButton(w, actions.canRun(w), { actions.run(w) }, { actions.runOther(w) }, iconOnly = true, tonal = true)
                }
            if (withMenu)
                WorkflowMenu(
                    w, { actions.edit(w) }, { actions.copy(w) }, { actions.delete(w) }, actions.moveUp(w), actions.moveDown(w),
                    onRunOther = if (reason == null) ({ actions.runOther(w) }) else null,
                    runOtherEnabled = actions.canRun(w),
                    extra = actions.transfer(w),
                )
        }
    }
}

/** Folded groups of the grouped view (kept while the app runs). */
private val foldedGroups = mutableStateMapOf<String, Boolean>()

@Composable
private fun GroupHeader(model: DeviceModel?, isConnected: Boolean, count: Int) {
    val s = strings
    val key = model?.name ?: "all"
    val folded = foldedGroups[key] == true
    Row(
        Modifier.behindTour().fillMaxWidth().foldable(!folded) { foldedGroups[key] = !folded }
            .heightIn(min = MIN_TOUCH_TARGET).padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VIcon(if (folded) VapoIcons.ChevronRight else VapoIcons.ExpandMore, modifier = Modifier.padding(end = Spacing.s))
        val name = model?.let { s.modelName(it) } ?: s.allDevices
        val connected = s.connection(ConnectionState.Connected)
        Text(
            name + (if (isConnected) " · ●" else "") + "  ($count)",
            // The dot is only drawn: a screen reader gets the word instead
            if (isConnected) Modifier.semantics { contentDescription = "$name, $connected ($count)" } else Modifier,
            style = MaterialTheme.typography.titleSmall,
            color = if (isConnected) VapoTheme.status.ready.color else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Detail page of the compact/grouped views: all steps and every action. */
@Composable
private fun WorkflowDetail(w: Workflow, actions: WorkflowActions, onBack: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val reason = actions.reason(w)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        VapoTopBar(w.name, Modifier.bleed(Spacing.screenEdge), onBack = onBack) {
            FavoriteButton(w) { actions.favorite(w, it) }
            LockButton(w.lock) { actions.lock(w, it) }
        }
        Text(w.metaLine(s), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TempProfile(w.targetProfile, Modifier.fillMaxWidth().height(48.dp))
        if (reason == null)
            WorkflowStartButton(
                w, actions.canRun(w), { actions.run(w) }, { actions.runOther(w) }, fill = true,
                onStartWithBalloons = { actions.runBalloons(w, it) },
            )
        else
            ReasonLine(reason)
        Text(s.stepsTitle, style = MaterialTheme.typography.titleMedium)
        w.steps.forEachIndexed { i, step ->
            Text("${i + 1}. ${step.describe(s, u)}", style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = { actions.edit(w) }, enabled = w.canEdit) { Text(s.edit) }
            OutlinedButton(onClick = { actions.copy(w) }) { Text(s.copy) }
            actions.transfer(w).forEach { e -> OutlinedButton(onClick = e.action) { IconLabel(e.icon, e.label) } }
            OutlinedButton(onClick = { actions.delete(w); if (w.canDelete) onBack() }, enabled = w.canDelete) { Text(s.delete) }
        }
        if (!w.canEdit)
            Text(s.lockedHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
