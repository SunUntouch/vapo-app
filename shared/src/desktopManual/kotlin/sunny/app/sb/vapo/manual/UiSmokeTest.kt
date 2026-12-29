@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package sunny.app.sb.vapo.manual

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.offerImport
import sunny.app.sb.vapo.app.startRecording
import sunny.app.sb.vapo.app.toggleHeater
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowStep

/*
 * UI smoke test (inbox/vapo-app#129, groundwork for the UI review #79): builds the pages of the app
 * in edge states (nothing there, connection lost while a page or sheet is open, odd sessions and
 * workflows, entries that vanish while open, many sessions) and in several variants (language,
 * theme, window width, font size, °F). No picture comparison: a case passes when the scene builds
 * and settles without an exception, the expected page shows and system back works.
 *
 * Found bugs are not fixed here: the case gets a [SmokeCase.skip] reason and the finding goes to the
 * report. Tappable elements without a label or smaller than 48 dp are only reported.
 *
 * Run: ./gradlew :shared:uiSmokeTest [-PsmokeCases=name1,name2] [-PsmokeVariants=base,en-light]
 * Report: shared/build/ui-smoke/report.md
 */

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** Minimum touch target in dp (Material / Android accessibility guideline). */
private const val MIN_TOUCH_DP = 48f

/** Smoke rendering density: dp sizes do not depend on it, a small one keeps the scenes fast. */
private const val SMOKE_DENSITY = 1f

/**
 * One page in one edge state; [run] builds it and checks it. [skip] holds the reason of a known bug,
 * [skipIn] the reason per variant name where only some variants fail.
 */
internal class SmokeCase(
    val page: String,
    val state: String,
    val skip: String? = null,
    val skipIn: Map<String, String> = emptyMap(),
    val run: ShotScope.() -> Unit,
) {
    val name get() = "$page/$state"
}

/** One variant all cases run in. */
internal class SmokeVariant(
    val name: String,
    val language: AppLanguage = AppLanguage.German,
    val theme: ThemeMode = ThemeMode.Dark,
    val widthDp: Int = 412,
    val heightDp: Int = 915,
    val fontScale: Float = 1f,
    val settings: (AppSettings) -> AppSettings = { it },
    /** Pages this variant runs on; null = all (°F only matters where temperatures show). */
    val pages: Set<String>? = null,
)

/** Pages with little room for a lot: dialogs, sheets and what filled up the height before (inbox/vapo-app#150). */
private val tightPages = setOf("dialogs", "sheets", "usage", "balloons")

internal val smokeVariants = listOf(
    SmokeVariant("base"),
    SmokeVariant("en-light", language = AppLanguage.English, theme = ThemeMode.Light),
    SmokeVariant("w320", widthDp = 320, heightDp = 640),
    SmokeVariant("w1200", widthDp = 1200, heightDp = 800),
    SmokeVariant("font200", fontScale = 2f),
    // Tight ones: a small phone, a phone on its side, and both with the largest font
    SmokeVariant("w320-font200", widthDp = 320, heightDp = 640, fontScale = 2f, pages = tightPages),
    SmokeVariant("landscape", widthDp = 800, heightDp = 360, pages = tightPages),
    SmokeVariant("landscape-font200", language = AppLanguage.English, widthDp = 800, heightDp = 360, fontScale = 2f, pages = tightPages),
    SmokeVariant("fahrenheit", language = AppLanguage.English, settings = { it.copy(tempUnit = TempUnitSetting.Fahrenheit) },
        pages = setOf("device", "device-sheet", "hose", "balloons", "workflow-editor", "workflow-run", "remote-sheet", "session-detail", "statistics", "compare"),
    ),
)

/** Fails the case unless one of [texts] shows (substring, merged tree). */
internal fun ShotScope.expect(vararg texts: String) {
    val found = texts.any { t -> ui.onAllNodes(hasText(t, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    if (!found)
        throw AssertionError("expected page not shown: none of ${texts.toList()} found")
}

/** Presses system back and checks that one of [texts] shows afterwards. */
internal fun ShotScope.backTo(vararg texts: String) {
    back()
    expect(*texts)
}

/** Whether a tappable element with the text [text] exists (for optional steps). */
private fun ShotScope.has(text: String) =
    ui.onAllNodes(hasText(text, substring = true) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

/** Taps the button [text] of the open dialog; the page behind it can have one of the same name. */
private fun ShotScope.tapInDialog(text: String) {
    ui.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
    settle()
}

/** What the user reads or operates: it must be possible to bring all of it into view. */
private val worthSeeing = hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) or
    SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

/**
 * Fails when something of the open dialog or sheet is cut off and cannot be scrolled into view: no size at
 * all, cut at the side, or a button that is not fully visible. A text may be longer than the screen, a button may not.
 */
private fun ShotScope.expectAllInReach() {
    expandSheet()
    val nodes = ui.onAllNodes(worthSeeing and hasAnyAncestor(isDialog()))
    val count = nodes.fetchSemanticsNodes().size
    check(count > 1) { "nothing open" }
    val lost = (0 until count).mapNotNull { i ->
        scrollIntoView(nodes[i])
        val node = nodes[i].fetchSemanticsNode()
        val size = node.size
        val seen = node.boundsInRoot
        val button = SemanticsActions.OnClick in node.config || SemanticsActions.SetProgress in node.config
        val overhang = ui.density.density * if (SemanticsActions.SetProgress in node.config) SLIDER_OVERHANG_DP else TOUCH_OVERHANG_DP
        val ok = size.width > 0 && size.height > 0 && seen.width >= size.width - overhang &&
            (if (button) seen.height >= minOf(size.height - 1f, TALL_ROW_DP) else seen.height > 0)
        if (ok) null else "${labelOf(node)} (${size.width}x${size.height}, seen ${seen.width.toInt()}x${seen.height.toInt()})"
    }
    check(lost.isEmpty()) { "out of reach: ${lost.joinToString()}" }
    val cut = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
        .fetchSemanticsNodes().filter { isCutOrBroken(it) }
    check(cut.isEmpty()) { "text cut off or broken inside a word: ${cut.joinToString { labelOf(it) }}" }
}

/**
 * Whether the text of [node] is wider than its place, or a line of it ends in the middle of a word that is not so long
 * that it has to ("Datenschutzerklärung" on a small phone with the largest font).
 */
private fun isCutOrBroken(node: SemanticsNode): Boolean {
    val layouts = mutableListOf<TextLayoutResult>()
    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    return layouts.any { layout ->
        val text = layout.layoutInput.text.text
        (0 until layout.lineCount).any { line ->
            val end = layout.getLineEnd(line)
            // didOverflowWidth is no help: it is set for every text that is narrower than the room it was offered
            layout.getLineRight(line) - layout.getLineLeft(line) > layout.size.width + 1 ||
                line < layout.lineCount - 1 && end in 1 until text.length && breaksShortWord(text, end)
        }
    }
}

/** The touch area of a button may be a little wider than its picture; only the picture has to fit. */
private const val TOUCH_OVERHANG_DP = 4

/** True if [at] lies inside a word of [text] with fewer than [LONG_WORD] letters. */
private fun breaksShortWord(text: String, at: Int): Boolean {
    val before = text.substring(0, at).takeLastWhile { it.isLetter() }
    val after = text.substring(at).takeWhile { it.isLetter() }
    return before.isNotEmpty() && after.isNotEmpty() && before.length + after.length < LONG_WORD
}

private const val LONG_WORD = 12

/** A slider reports the room for its thumb too, 10 dp more than its track on both sides. */
private const val SLIDER_OVERHANG_DP = 20

/** A row with a switch and a long text is one button and can be taller than the screen: this much of it is enough. */
private const val TALL_ROW_DP = 150f

/** Pulls a half open sheet up, like a user who wants to see the rest. */
private fun ShotScope.expandSheet() {
    val half = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand) and SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
    if (half.fetchSemanticsNodes().isEmpty())
        return
    half.onFirst().performSemanticsAction(SemanticsActions.Expand)
    settle()
}

/** The text or description of [node], for messages. */
private fun labelOf(node: SemanticsNode): String {
    val description = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
    return description.ifBlank { node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty() }.trim()
}

/** A dialog or sheet that [open] brings up; everything in it has to be in reach. */
private fun reachCase(page: String, name: String, configure: (AppSettings) -> AppSettings = { it }, open: ShotScope.() -> Unit) =
    SmokeCase(page, name) {
        app.start(configure)
        open()
        expectAllInReach()
    }

/** Opens the settings page [title]. */
private fun ShotScope.openSettingsPage(title: String) {
    app.usageShown = true
    connectVolcano()
    openSettings()
    tap(title)
}

private fun ShotScope.editorWithUnsavedWork() {
    app.workflows.replaceAll(emptyList())
    openEditorWith("Offen", listOf(WorkflowStep.SetTarget(180.0)))
    ui.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("Anders")
    settle()
    back()
}

private val knownVolcano = KnownDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, DeviceModel.VolcanoHybrid)

/** Opens the sheet of the remembered device from the overview. */
private fun ShotScope.openDeviceSheet() {
    settle()
    tapIcon(s.deviceSettings)
    expandSheet()
}

/** Every dialog and sheet of the app, once each (the backup ones and the voice of the tour need their own setup). */
@Suppress("LongMethod") // a plain list of cases
private fun reachCases(): List<SmokeCase> = listOf(
    reachCase("dialogs", "tour-offer", { it.copy(tutorial = it.tutorial.copy(offerPending = true)) }) { settle() },
    reachCase("dialogs", "tour-choice") {
        openSettings()
        tap(s.tutorialOpen)
    },
    reachCase("dialogs", "about") { openSettingsPage(s.pageAbout) },
    reachCase("dialogs", "quick-temperature") {
        openSettings()
        tap(s.quickTempAdd)
    },
    reachCase("dialogs", "edit-device", { it.copy(knownDevices = listOf(knownVolcano)) }) {
        openDeviceSheet()
        tap(s.edit)
    },
    reachCase("dialogs", "forget-device", { it.copy(knownDevices = listOf(knownVolcano)) }) {
        openDeviceSheet()
        tap(s.forgetDevice)
        expect(s.reallyForget)
    },
    reachCase("dialogs", "maintenance-task", { it.copy(maintenanceReminders = true, knownDevices = listOf(knownVolcano)) }) {
        openSettingsPage(s.pageReminders)
        tap(s.maintenanceAdd)
        expect(s.maintenanceNew)
    },
    reachCase("dialogs", "session-note") {
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        openNotedSession()
        tap(s.editNote)
    },
    reachCase("dialogs", "import") {
        app.controller.offerImport(WorkflowExchange.toFile((1..12).map { Workflow(id = "w$it", name = "Ablauf $it mit einem längeren Namen", steps = listOf(WorkflowStep.Wait(1))) }))
        settle()
    },
    reachCase("dialogs", "restore") {
        app.controller.offerImport(smokeBackup(app.settings.settings.value).encode())
        settle()
    },
    reachCase("dialogs", "unsaved-work") { editorWithUnsavedWork() },
    reachCase("dialogs", "heater-off-later") {
        app.workflows.replaceAll(listOf(Workflow(id = "one", name = "Kurz", steps = listOf(WorkflowStep.SetTarget(180.0)))))
        connectVolcano()
        tap(s.tabWorkflows)
        tapIcon(s.startOptions)
        tap(s.startHeaterLater)
    },
    reachCase("dialogs", "qr-code") {
        app.workflows.replaceAll(listOf(Workflow(id = "one", name = "Kurz", steps = listOf(WorkflowStep.SetTarget(180.0)))))
        connectVolcano()
        tap(s.tabWorkflows)
        // The last one belongs to the workflow, the first one to the page
        ui.onAllNodes(hasContentDescription(s.more) and hasClickAction()).onLast().performClick()
        settle()
        tap(s.showQr)
    },
    reachCase("dialogs", "reset-usage") {
        openSettingsPage(s.usageOpen)
        tap(s.usageReset)
    },
    reachCase("dialogs", "delete-curves") {
        val sessions = manySessions(40)
        app.scope.launch { app.sessions.replaceAll(sessions.map { it.summary() }, sessions) }
        settle(appMs = 100)
        tap(s.history)
        tapIcon(s.historySettings)
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        settle()
        expect(s.deleteCurvesTitle(20))
    },
    reachCase("sheets", "balloons") {
        connectVolcano()
        tap(s.balloonManage)
    },
    reachCase("sheets", "balloon-is-measured") {
        connectVolcano()
        tap(s.balloonManage)
        expandSheet()
        tap(s.balloonMeasureNew)
        settle(appMs = 5_000)
    },
    reachCase("dialogs", "balloon-name") {
        connectVolcano()
        tap(s.balloonManage)
        expandSheet()
        tap(s.balloonMeasureNew)
        settle(appMs = 5_000)
        tap(s.balloonFull)
        expect(s.balloonName)
    },
    reachCase("sheets", "device-settings") {
        connectVolcano()
        tapIcon(s.deviceSettings)
        settle(appMs = 2_000)
    },
    reachCase("sheets", "devices") {
        connectVolcano()
        ui.onNode(hasContentDescription(s.switchDevice, substring = true)).performClick()
        settle()
    },
    reachCase("sheets", "hose", { it.copy(controlTab = ControlTab.Hose) }) {
        connectVolcano()
        tapIcon(s.settingsLabel)
    },
    reachCase("sheets", "history-settings") {
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        tap(s.history)
        tapIcon(s.historySettings)
    },
    reachCase("sheets", "remote", { it.copy(remoteOnStart = true) }) {
        connectVolcano()
        app.controller.startWorkflow(stairs)
        settle(appMs = 5_000)
    },
    // The controls filled the height on a phone on its side, the counts below had no room
    SmokeCase("usage", "with-counts") {
        app.start()
        openSettingsPage(s.usageOpen)
        // The scroll waits for its animation, see scrollIntoView
        ui.mainClock.autoAdvance = true
        ui.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("screen.", substring = true))
        ui.mainClock.autoAdvance = false
        settle()
        val row = ui.onAllNodes(hasText("screen.", substring = true)).fetchSemanticsNodes().first()
        check(row.boundsInRoot.height >= row.size.height - 1) { "no room for the counts" }
    },
)

private fun ShotScope.closeWindowWhileRecording() {
    app.start()
    connectVolcano()
    var closed = 0
    app.controller.startRecording()
    app.controller.toggleHeater()
    settle(appMs = 5_000)
    check(app.closeGuard.ask { closed++ }) { "a question that is not reported could stay in a minimized window" }
    settle()
    expect(s.discardRecordingTitle)
    check(app.controller.recorder.isRecording) { "the recording ended before the user has answered" }
    tapInDialog(s.keepRecording)
    check(closed == 0 && app.controller.recorder.isRecording) { "the user wanted to go on recording" }
    app.closeGuard.ask { closed++ }
    settle()
    tapInDialog(s.discard)
    check(closed == 1 && !app.controller.recorder.isRecording) { "not closed after discarding: $closed" }
    check(!app.closeGuard.ask { closed++ } && closed == 2) { "nothing unsaved any more, but it did not close" }

    // Saving keeps it as a workflow
    val before = app.workflows.workflows.value.size
    app.controller.startRecording()
    app.controller.toggleHeater()
    app.controller.setTarget(195.0)
    settle(appMs = 5_000)
    app.controller.toggleHeater()
    settle(appMs = 5_000)
    app.closeGuard.ask { closed++ }
    settle()
    tapInDialog(s.save)
    check(closed == 3) { "not closed after saving: $closed" }
    check(app.workflows.workflows.value.size == before + 1) { "the recording was not saved" }
}

private fun ShotScope.connectVolcano() {
    app.controller.connect(ManualApp.demoVolcano)
    settle(appMs = 2_000)
}

/** Lets a dropped connection play out: reconnect attempts fail, the app shows the device as gone. */
private fun ShotScope.dropAndSettle() {
    app.dropConnection()
    settle(appMs = 15_000)
}

private val ShotScope.stairs: Workflow
    get() = app.workflows.workflows.value.first { it.id == "default-volcano-stairs" }

/** A step this version does not know (inbox/vapo-app#140). */
private val newerStep = WorkflowStep.Unknown(JsonObject(mapOf("type" to JsonPrimitive("fanStop"))))

private const val NOTE = "Smoke-Notiz"

/** A backup of another phone: one workflow, one session. [settings] because "Replace" takes over the language as well. */
private fun smokeBackup(settings: AppSettings): Backup {
    val session = smokeSession("phone", 1, 60, listOf(Sample(0, 170.0, 180.0, heater = true), Sample(60, 180.0, 180.0, heater = true)))
    return Backup(
        createdAt = currentTimeMillis(),
        settings = settings,
        workflows = listOf(Workflow(id = "phone", name = "Handy")),
        sessions = listOf(session.summary()),
        curves = listOf(session),
    )
}

private fun ShotScope.shows(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

/** Like [expect], but gives work on background threads some real time first. */
private fun ShotScope.waitFor(text: String) {
    repeat(WAIT_ROUNDS) {
        if (shows(text))
            return
        Thread.sleep(WAIT_MS)
        settle(appMs = WAIT_MS)
    }
    expect(text)
}

private const val WAIT_ROUNDS = 100
private const val WAIT_MS = 20L

/** A session of the demo Volcano that started [daysAgo] days ago and has the given [samples]. */
private fun smokeSession(id: String, daysAgo: Int, durationSec: Int, samples: List<Sample>): Session {
    val start = currentTimeMillis() - daysAgo * DAY - 2 * 60 * MINUTE
    return Session(
        id = id,
        address = DemoBlePlatform.VOLCANO_ADDRESS,
        label = "Volcano",
        model = DeviceModel.VolcanoHybrid,
        startedAt = start,
        endedAt = start + durationSec * 1000L,
        samples = samples,
    )
}

/** Stores [session] with the note [NOTE] (the list row is tapped by it). */
private fun ShotScope.addSession(session: Session) {
    app.sessions.save(session)
    app.sessions.annotate(session.id, NOTE, 3)
    settle(appMs = 100)
}

/** Opens the history tab, the session with [NOTE] and checks the detail page. */
private fun ShotScope.openNotedSession() {
    tap(s.history)
    tap(NOTE, substring = true)
    expect(NOTE)
}

/** A workflow with [steps], saved and opened in the editor from the workflows tab. */
private fun ShotScope.openEditorWith(name: String, steps: List<WorkflowStep>): Workflow {
    val workflow = Workflow(id = "smoke-workflow", name = name, model = DeviceModel.VolcanoHybrid, steps = steps)
    app.workflows.save(workflow)
    connectVolcano()
    tap(s.tabWorkflows)
    tap(name.take(20), substring = true)
    expect(name.take(20))
    return workflow
}

private fun manySessions(count: Int): List<Session> = (0 until count).map { i ->
    val samples = (0..10).map { t -> Sample(t * 30, 150.0 + t * 4, 190.0, heater = true, pump = t % 3 == 0) }
    smokeSession("many-$i", i / 3, 300 + i % 600, samples)
}

private fun ShotScope.openSettings() = tapIcon(s.appSettings)

/** Leaves a page with the arrow of its top bar and checks that one of [texts] shows. */
private fun ShotScope.leaveByArrow(vararg texts: String) {
    tapIcon(s.back)
    expect(*texts)
}

/** Whether an icon button with the description [description] is offered. */
private fun ShotScope.hasIcon(description: String) =
    ui.onAllNodes(hasContentDescription(description) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

/** The edge-state cases. Each starts from a fresh app. */
@Suppress("LongMethod") // a plain list of cases
internal fun smokeCases(): List<SmokeCase> = listOf(
    // --- Start / scan / devices ---
    SmokeCase("scan", "no-devices-found") {
        app.extraSettings = app.extraSettings.let { previous -> { previous(it).copy(demoDevices = false) } }
        app.start()
        settle(appMs = 5_000)
    },
    SmokeCase("scan", "demo-devices-found") {
        app.start()
        settle(appMs = 1_500)
        expect(DemoBlePlatform.VOLCANO_NAME)
    },
    SmokeCase("device", "unreachable") {
        app.start()
        app.unreachable = true
        app.controller.connect(ManualApp.demoVolcano)
        settle(appMs = 10_000)
    },
    SmokeCase("device", "connected-then-back") {
        app.start()
        connectVolcano()
        expect(s.tabWorkflows)
        back()
    },
    SmokeCase("device", "connection-lost-while-heating") {
        app.start()
        connectVolcano()
        app.controller.setTarget(190.0)
        app.controller.toggleHeater()
        settle(appMs = 10_000)
        dropAndSettle()
    },
    SmokeCase("device-sheet", "connection-lost-while-open") {
        app.start()
        connectVolcano()
        tapIcon(s.deviceSettings)
        settle(appMs = 2_000)
        dropAndSettle()
    },
    SmokeCase("hose", "tab-open") {
        app.start { it.copy(controlTab = ControlTab.Hose) }
        connectVolcano()
        expect(s.tabHose)
    },
    SmokeCase("hose", "connection-lost") {
        app.start { it.copy(controlTab = ControlTab.Hose) }
        connectVolcano()
        dropAndSettle()
    },
    // --- Balloons ---
    SmokeCase("balloons", "none") {
        app.start { it.copy(balloons = emptyList()) }
        connectVolcano()
        tap(s.balloonManage)
        expect(s.balloonMeasureNew)
        back()
    },
    SmokeCase("balloons", "measure-connection-lost") {
        app.start()
        connectVolcano()
        tap(s.balloonManage)
        expandSheet()
        tap(s.balloonMeasureNew)
        settle(appMs = 2_000)
        dropAndSettle()
    },
    SmokeCase("balloons", "deleted-while-open") {
        app.start { it.copy(balloons = listOf(BalloonProfile(id = "smoke-balloon", name = "Smoke-Ballon", measurementsMs = listOf(20_000)))) }
        connectVolcano()
        tap(s.balloonManage)
        if (has("Smoke-Ballon"))
            tap("Smoke-Ballon", substring = true)
        app.scope.launch { app.settings.updateUncounted { it.copy(balloons = emptyList()) } }
        settle(appMs = 500)
        back()
    },
    // --- Workflows ---
    SmokeCase("workflows", "none") {
        app.start()
        app.workflows.replaceAll(emptyList())
        connectVolcano()
        tap(s.tabWorkflows)
    },
    SmokeCase("workflow-editor", "no-steps") {
        app.start()
        openEditorWith("Leerer Ablauf", emptyList())
        back()
    },
    SmokeCase("workflow-editor", "100-steps") {
        app.start()
        openEditorWith("Hundert Schritte", (0 until 100).map { if (it % 2 == 0) WorkflowStep.SetTarget(170.0 + it % 40) else WorkflowStep.Pump(5) })
        back()
    },
    SmokeCase("workflow-editor", "very-long-name") {
        app.start()
        openEditorWith("Sehr langer Ablaufname ".repeat(12).trim(), listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(10)))
        back()
    },
    SmokeCase("workflow-editor", "deleted-balloon-reference") {
        app.start { it.copy(balloons = emptyList()) }
        openEditorWith("Geisterballon", listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.FillBalloon("gone-balloon", "Weg", 20_000)))
        back()
    },
    SmokeCase("workflow-editor", "deleted-while-open") {
        app.start()
        val workflow = openEditorWith("Verschwindet", listOf(WorkflowStep.SetTarget(180.0)))
        app.workflows.delete(workflow.id)
        settle(appMs = 500)
        back()
    },
    // The desktop window closes (inbox/vapo-app#137): unsaved work is asked about first
    SmokeCase("workflow-editor", "close-window-while-recording") { closeWindowWhileRecording() },
    SmokeCase("workflow-editor", "step-of-a-newer-app") {
        app.start()
        // Alone in the list: on a small screen the second card lies below the floating buttons
        app.workflows.replaceAll(emptyList())
        openEditorWith("Aus Version 1.1", listOf(WorkflowStep.SetTarget(180.0), newerStep))
        // The lanes are drawn: only their description has text
        ui.onNode(hasContentDescription(s.unknownStep, substring = true)).assertExists()
        tap(s.editorList)
        expect(s.unknownStep)
        tap(s.unknownStep, substring = true)
        expect(s.unknownStepHint)
        back()
    },
    // It can be saved, but the editor says why it will not start (inbox/vapo-app#136)
    SmokeCase("workflow-editor", "too-many-steps") {
        app.start()
        app.workflows.replaceAll(emptyList())
        openEditorWith("Zu lang", listOf(WorkflowStep.Wait(1)) + List(3) { WorkflowStep.Repeat(100, 50) })
        expect(s.hasTooManySteps.drop(1))
        back()
    },
    SmokeCase("workflow-run", "step-of-a-newer-app") {
        app.start()
        connectVolcano()
        app.controller.startWorkflow(Workflow(id = "newer", name = "Aus Version 1.1", steps = listOf(WorkflowStep.SetTarget(180.0), newerStep)))
        settle(appMs = 2_000)
        expect(s.hasUnknownStep)
    },
    SmokeCase("restore", "backup-of-a-newer-app") {
        app.start()
        app.controller.offerImport("""{"format":"${Backup.FORMAT}","version":1,"settings":{"language":"Klingon"}}""")
        settle(appMs = 500)
        expect(s.restoreIncomplete)
    },
    SmokeCase("workflow-run", "deleted-balloon-reference") {
        app.start { it.copy(balloons = emptyList()) }
        connectVolcano()
        app.controller.startWorkflow(Workflow(id = "ghost", name = "Geisterballon", steps = listOf(WorkflowStep.FillBalloon("gone-balloon", "Weg", 2_000))))
        settle(appMs = 10_000)
    },
    SmokeCase("workflow-run", "connection-lost") {
        app.start()
        connectVolcano()
        app.controller.startWorkflow(stairs)
        settle(appMs = 20_000)
        dropAndSettle()
    },
    SmokeCase("remote-sheet", "connection-lost-while-open") {
        app.start { it.copy(remoteOnStart = true) }
        connectVolcano()
        app.controller.startWorkflow(stairs)
        settle(appMs = 40_000)
        dropAndSettle()
    },
    // --- History ---
    SmokeCase("history", "no-sessions") {
        app.start()
        tap(s.history)
        expect(s.noSessions, s.historyEmpty)
    },
    SmokeCase("statistics", "no-sessions") {
        app.start()
        tap(s.history)
        tap(s.statistics)
    },
    SmokeCase("log", "no-sessions") {
        app.start()
        tap(s.history)
        tap(s.sectionProtocol)
    },
    SmokeCase("session-detail", "no-curve") {
        app.start()
        addSession(smokeSession("no-curve", 0, 600, emptyList()))
        openNotedSession()
        leaveByArrow(s.history)
    },
    SmokeCase("session-detail", "one-sample") {
        app.start()
        addSession(smokeSession("one-sample", 0, 600, listOf(Sample(0, 180.0, 185.0, heater = true, pump = false))))
        openNotedSession()
        leaveByArrow(s.history)
    },
    SmokeCase("session-detail", "duration-zero") {
        app.start()
        addSession(smokeSession("zero", 0, 0, listOf(Sample(0, 180.0, 185.0, heater = true, pump = false))))
        openNotedSession()
        leaveByArrow(s.history)
    },
    SmokeCase("session-detail", "deleted-while-open") {
        app.start()
        addSession(smokeSession("vanishes", 0, 600, manySessions(1).first().samples))
        openNotedSession()
        app.sessions.delete("vanishes")
        settle(appMs = 500)
        leaveByArrow(s.history)
    },
    SmokeCase("statistics", "one-session") {
        app.start()
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        tap(s.history)
        tap(s.statistics)
        if (has(s.periodMonth))
            tap(s.periodMonth)
    },
    SmokeCase("compare", "one-session") {
        app.start()
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        tap(s.history)
        // One session cannot be compared: the action is not offered
        if (hasIcon(s.compareSessions))
            throw AssertionError("compare offered for a single session")
    },
    SmokeCase("compare", "two-sessions-one-without-curve") {
        app.start()
        addSession(smokeSession("with-curve", 0, 600, manySessions(1).first().samples))
        addSession(smokeSession("without-curve", 1, 600, emptyList()))
        tap(s.history)
        tapIcon(s.compareSessions)
        ui.onAllNodes(hasText(NOTE, substring = true) and hasClickAction()).fetchSemanticsNodes().indices.forEach { i ->
            val node = ui.onAllNodes(hasText(NOTE, substring = true) and hasClickAction())[i]
            node.performClick()
            settle()
        }
        tap(s.compareSelected(2))
        expect(s.compareTitle)
        leaveByArrow(s.history)
    },
    SmokeCase("history", "system-back-from-list") {
        app.start()
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        tap(s.history)
        backTo(s.tabWorkflows, DemoBlePlatform.VOLCANO_NAME)
    },
    SmokeCase("session-detail", "system-back") {
        app.start()
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        openNotedSession()
        backTo(s.history)
    },
    SmokeCase("session-detail", "delete-and-undo") {
        app.start()
        addSession(smokeSession("only", 0, 600, manySessions(1).first().samples))
        openNotedSession()
        tap(s.delete)
        expect(s.noSessions)
        tap(s.undo)
        expect(NOTE)
    },
    SmokeCase("compare", "curves-that-cannot-be-read") {
        app.start()
        val sessions = manySessions(3)
        app.scope.launch {
            app.sessions.replaceAll(sessions.map { it.summary() }, sessions)
            sessions.drop(1).forEach { app.store.delete("session-${it.id}.json") }
        }
        settle(appMs = 100)
        tap(s.history)
        tapIcon(s.compareSessions)
        tap(s.selectAll)
        tap(s.compareSelected(3))
        expect(s.sessionsUnreadable(2))
        leaveByArrow(s.history)
    },
    SmokeCase("history", "2000-sessions") {
        app.start()
        val sessions = manySessions(2_000)
        app.scope.launch { app.sessions.replaceAll(sessions.map { it.summary() }, emptyList()) }
        settle(appMs = 100)
        tap(s.history)
        tap(s.statistics)
        if (has(s.periodMonth))
            tap(s.periodMonth)
    },
    // --- Settings ---
    SmokeCase("settings", "pages-and-back") {
        app.start()
        connectVolcano()
        openSettings()
        for (page in listOf(s.design, s.pageWorkflowsRecording, s.pageReminders, s.pageSafety, s.pageNotifications, s.pageBackup, s.usageOpen))
        {
            if (!has(page))
                continue
            tap(page)
            expect(page)
            backTo(s.pageSafety)
        }
    },
    // --- Backup ---
    SmokeCase("backup", "restore-on-an-empty-device") {
        app.start()
        app.controller.offerImport(smokeBackup(app.settings.settings.value).encode())
        settle()
        expect(s.restoreEmptyDevice)
        tap(s.backupReplace)
        waitFor(s.restoredText)
        tap(s.ok)
        check(app.sessions.summaries.value.size == 1) { "the session of the backup is missing" }
    },
    SmokeCase("backup", "merge-into-own-data") {
        app.start()
        app.workflows.save(Workflow(id = "own", name = "Eigener"))
        app.controller.offerImport(smokeBackup(app.settings.settings.value).encode())
        settle()
        check(!shows(s.restoreEmptyDevice)) { "this device is not empty" }
        tap(s.backupMerge)
        waitFor(s.message(AppMessage.BackupMerged(1, 1, 0), TempUnit.Celsius))
    },
    SmokeCase("widget-settings", "open") {
        app.start()
        connectVolcano()
        openSettings()
        tap(s.pageNotifications)
        tap(s.customizeWidgets)
        back()
    },
    SmokeCase("settings", "about-dialog-connection-lost") {
        app.start()
        connectVolcano()
        openSettings()
        tap(s.pageAbout)
        dropAndSettle()
    },
    SmokeCase("settings", "no-device-connected") {
        app.start()
        settle(appMs = 1_500)
        if (has(s.appSettings))
            tap(s.appSettings)
        else
            tapIcon(s.appSettings)
        expect(s.pageSafety)
    },
) + reachCases()

/** One tappable element worth a look: no label, or smaller than [MIN_TOUCH_DP]. */
private data class A11yHit(val page: String, val label: String, val widthDp: Int, val heightDp: Int, val unlabeled: Boolean)

/** Collects the tappable elements of the current scene without text/description or below 48 dp. */
@OptIn(ExperimentalTestApi::class)
private fun ShotScope.a11yHits(page: String): List<A11yHit> =
    ui.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { node ->
        val config = node.config
        val text = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()
        val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        val label = (description.ifBlank { text }).trim()
        val w = node.size.width / SMOKE_DENSITY
        val h = node.size.height / SMOKE_DENSITY
        // Zero-size nodes are off screen or not laid out (e.g. behind a sheet): not a target
        if (w <= 0f || h <= 0f)
            return@mapNotNull null
        val small = w < MIN_TOUCH_DP || h < MIN_TOUCH_DP
        if (label.isEmpty() || small) A11yHit(page, label.take(40), w.toInt(), h.toInt(), label.isEmpty()) else null
    }

private class Outcome(val case: SmokeCase, val variant: SmokeVariant, val error: Throwable?, val ms: Long)

/** Whether [case] runs in [variant] (not skipped, page chosen for the variant). */
private fun runsIn(case: SmokeCase, variant: SmokeVariant) =
    case.skip == null && variant.name !in case.skipIn && (variant.pages == null || case.page in variant.pages)

/** Runs one [case] in one [variant]; adds the accessibility hits of the base variant to [a11y]. */
@Suppress("TooGenericExceptionCaught") // every failure is a finding of the report
private fun runOne(case: SmokeCase, variant: SmokeVariant, a11y: MutableSet<A11yHit>): Outcome {
    val t0 = System.nanoTime()
    val error = try
    {
        val shot = Shot(case.name) {
            case.run(this)
            // The accessibility list comes from the base variant only (the others repeat it)
            if (variant.name == smokeVariants.first().name)
                a11y += a11yHits(case.name)
        }
        render(
            variant.language, shot, variant.widthDp, variant.heightDp, SMOKE_DENSITY, variant.theme,
            fontScale = variant.fontScale, capture = false,
            prepare = { it.extraSettings = variant.settings },
        )
        null
    }
    catch (e: Throwable)
    {
        e
    }
    return Outcome(case, variant, error, (System.nanoTime() - t0) / 1_000_000)
}

/** The Markdown report: failures, skipped cases, accessibility list. */
private fun report(cases: List<SmokeCase>, variants: List<SmokeVariant>, outcomes: List<Outcome>, a11y: Set<A11yHit>, totalSec: Long) = buildString {
    val failed = outcomes.filter { it.error != null }
    appendLine("# UI smoke test report")
    appendLine()
    appendLine("${outcomes.size} runs (${cases.count { it.skip == null }} cases in ${variants.size} variants), ${failed.size} failed, " +
        "${cases.count { it.skip != null }} cases skipped everywhere, ${cases.sumOf { it.skipIn.size }} case/variant pairs skipped, " +
        "$totalSec s.")
    appendLine()
    appendLine("## Failures")
    appendLine()
    if (failed.isEmpty())
        appendLine("None.")
    failed.forEach { o ->
        val where = o.error?.stackTrace?.firstOrNull { it.className.startsWith("sunny.app.sb.vapo") }
        appendLine("- `${o.case.name}` in `${o.variant.name}`: ${o.error} (at $where)")
    }
    appendLine()
    appendLine("## Skipped (known bugs)")
    appendLine()
    cases.filter { it.skip != null }.forEach { appendLine("- `${it.name}`: ${it.skip}") }
    cases.forEach { c -> c.skipIn.forEach { (variant, reason) -> appendLine("- `${c.name}` in `$variant`: $reason") } }
    appendLine()
    appendLine("## Accessibility (report only, base variant)")
    appendLine()
    appendLine("Size = bounds of the tappable semantics node; Material may widen the touch area beyond it.")
    appendLine()
    appendLine("| Label | Size dp | Problem | Seen on (page/state) |")
    appendLine("|---|---|---|---|")
    // One row per element: the same button shows on many pages
    a11y.groupBy { Triple(it.label, it.widthDp to it.heightDp, it.unlabeled) }.forEach { (key, hits) ->
        val (label, size, unlabeled) = key
        val problem = listOfNotNull("no label".takeIf { unlabeled }, "< 48 dp".takeIf { size.first < MIN_TOUCH_DP || size.second < MIN_TOUCH_DP })
        val pages = hits.map { it.page }.distinct()
        val seen = pages.take(3).joinToString(", ") + if (pages.size > 3) " (+${pages.size - 3})" else ""
        appendLine("| ${label.ifEmpty { "–" }.replace("|", "/")} | ${size.first}×${size.second} | ${problem.joinToString(", ")} | $seen |")
    }
}

/** Comma-separated system property [name] as a set (empty = everything). */
private fun listProperty(name: String) = System.getProperty(name).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "build/ui-smoke").apply { mkdirs() }
    val onlyCases = listProperty("vapo.smokeCases")
    val onlyVariants = listProperty("vapo.smokeVariants")
    val cases = smokeCases().filter { onlyCases.isEmpty() || it.name in onlyCases || it.page in onlyCases }
    val variants = smokeVariants.filter { onlyVariants.isEmpty() || it.name in onlyVariants }
    val outcomes = mutableListOf<Outcome>()
    val a11y = linkedSetOf<A11yHit>()
    val started = System.nanoTime()
    for (variant in variants)
        for (case in cases.filter { runsIn(it, variant) })
        {
            val outcome = runOne(case, variant, a11y)
            outcomes += outcome
            val status = if (outcome.error == null) "ok  " else "FAIL"
            println("$status ${variant.name} ${case.name} (${outcome.ms} ms)${outcome.error?.let { ": $it" }.orEmpty()}")
        }
    val totalSec = (System.nanoTime() - started) / 1_000_000_000
    val file = File(outDir, "report.md")
    file.writeText(report(cases, variants, outcomes, a11y, totalSec))
    val failed = outcomes.count { it.error != null }
    println("Report: ${file.absolutePath}")
    println("${outcomes.size} runs, $failed failed, $totalSec s")
    // The app scopes are cancelled, but Skia/AWT threads may linger
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
