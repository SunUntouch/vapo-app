package sunny.app.sb.vapo.app

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.history.CompareColors
import sunny.app.sb.vapo.history.CompareGroup
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunFailureCode
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionEvent
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.history.SessionStats
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.HistoryStat
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.settings.ScreenOnMode
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.settings.WidgetFunctionColors
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.settings.WidgetSpacing
import sunny.app.sb.vapo.settings.WidgetStyle
import sunny.app.sb.vapo.settings.WorkflowListView
import sunny.app.sb.vapo.settings.WorkflowSort
import sunny.app.sb.vapo.storage.SyncCount
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.usage.ScreenUsage
import sunny.app.sb.vapo.usage.SettingUsage
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * What the files in `desktopTest/resources/formats/1.0.0` hold, written out by hand ([FrozenFormatTest]). All of it is invented.
 *
 * These values belong to the files and stay as they are. A field that a later version adds is not listed here: the files lack
 * it, so its default is what has to come out.
 */
internal object Release100 {
    const val VOLCANO = "AA:BB:CC:00:00:01"
    const val VENTY = "AA:BB:CC:00:00:02"
    const val OTHER = "AA:BB:CC:00:00:03"

    /** Monday, 7 January 2030, 18:00 UTC. */
    const val START = 1_894_039_200_000L
    const val DAY = 86_400_000L

    /** When the files were written: 20 January 2030, 12:00 UTC. */
    const val NOW = 1_895_140_800_000L

    val theme = ThemeSettings(
        mode = ThemeMode.Dark, pureBlack = true, dynamicColor = true, highContrast = true,
        primary = "#102030", secondary = "#203040", tertiary = "#304050", cornerRadius = 4, fontScale = 1.25f,
    )

    val historySettings = HistorySettings(
        showCurrent = false, showTarget = false, showPump = false, showHeater = false, showMarkers = false,
        smoothCurrent = false, smoothTarget = false,
        stats = setOf(HistoryStat.Duration, HistoryStat.Heating, HistoryStat.Pump, HistoryStat.Average, HistoryStat.Max, HistoryStat.MaxTarget),
        showCard = false, cardMinutes = 60, defaultMinutes = 5, keepCurves = 300, curveLimitLost = true, runLog = true,
        compareColors = CompareColors.Grouped, compareColor = "#405060", compareGroup = CompareGroup.Month,
    )

    val safety = SafetySettings(
        maxTargetOn = true, maxTargetC = mapOf(VOLCANO to 190.5, VENTY to 185.0),
        heatWarnOn = true, heatWarnMin = 25, heatOffAfterWarn = true, heatOffGraceMin = 3,
    )

    val autoBackup = AutoBackupSettings(
        enabled = true, folderUri = "content://com.example.files/tree/vapo", folderName = "Vapo", keep = 12,
        lastAt = START + 1, lastHash = -123_456, lastSize = 65_432, lastError = "no space",
        sync = HistorySyncSettings(
            enabled = true, since = START + 2, otherSince = START + 3,
            oldMarkers = listOf(Tombstone("old", START + 4, known = listOf(START + 5), until = START + 6)),
            firstDone = true, lastAt = START + 7, lastFileAt = START + 8, lastChangeAt = START + 9,
            lastChange = SyncResult(SyncCount(added = 1, changed = 2, deleted = 3), SyncCount(added = 4, changed = 5, deleted = 6), balloonsAdded = 7),
            lastError = "not found",
            skipped = SkippedFile("vapo-desktop-backup-2030-01-09.json", SkipReason.WrongClock),
        ),
    )

    val hose = HoseSettings(
        enabled = true, hitSeconds = 11, stairs = true, stairStepC = 3, stairEvery = 2, stairMaxC = 205.5, idleOff = true, idleMinutes = 6,
    )

    val balloon = BalloonProfile("b-large", "Groß 🎈", measurementsMs = listOf(30_500, 31_000), stopPercent = 90)

    /** No field has its default. */
    val settings = AppSettings(
        theme = theme,
        language = AppLanguage.German,
        tempUnit = TempUnitSetting.Fahrenheit,
        quickTemps = listOf(176.7, 199.5),
        keepScreenOn = false,
        screenOn = ScreenOnMode.Active,
        readyNotification = true,
        readyQuietSec = 9,
        history = historySettings,
        recordStopOnHeaterOff = true,
        keepAlive = true,
        knownDevices = listOf(
            KnownDevice(
                VOLCANO, "S&B VOLCANO H", DeviceModel.VolcanoHybrid, customName = "Küche", badgeIcon = BadgeIcon.Leaf, badgeColor = "#506070",
                lastConnectedAt = START + 10,
            ),
            KnownDevice(VENTY, "S&B VY", DeviceModel.Venty, badgeIcon = BadgeIcon.Letters, lastConnectedAt = START + 11, lastBatteryPercent = 77),
            KnownDevice(OTHER, "S&B X", DeviceModel.Unknown),
        ),
        demoDevices = true,
        voiceControl = true,
        launcherShortcuts = true,
        notifyWorkflowEnd = true,
        notifyWorkflowHints = true,
        notifyConnectionLost = true,
        heatProgressNotification = true,
        safety = safety,
        autoBackup = autoBackup,
        workflowSort = WorkflowSort.Usage,
        workflowSortDescending = true,
        workflowFoldOthers = false,
        workflowListView = WorkflowListView.Grouped,
        widgetStyle = WidgetStyle.Custom,
        widgetOpacity = 40,
        widgetColor = "#607080",
        widgetListMode = WidgetListMode.Grid,
        widgetHidden = mapOf("7" to setOf("w-full", "w-lock")),
        widgetShowFavorites = false,
        widgetSpacing = WidgetSpacing.Airy,
        widgetColorByFunction = true,
        widgetFunctionColors = WidgetFunctionColors(
            temperature = "#111111", heater = "#222222", pump = "#333333", connect = "#444444", favorites = "#555555",
        ),
        widgetDevices = mapOf("7" to VOLCANO, "8" to VENTY),
        waitReminder = true,
        waitReminderIntervalSec = 45,
        waitReminderWatch = true,
        recordLongPauseAsTap = true,
        recordLongPauseSec = 90,
        controlTab = ControlTab.Hose,
        maintenanceReminders = true,
        maintenance = mapOf(
            VOLCANO to listOf(
                MaintenanceTask("m-days", "Wasser wechseln", every = 2, doneAt = START + 12, notifiedAt = START + 13, unit = MaintenanceUnit.Days),
                MaintenanceTask("m-hours", "Siebe reinigen", every = 12, unit = MaintenanceUnit.HeatingHours),
            ),
            VENTY to listOf(MaintenanceTask("m-sessions", "Screens", every = 5, doneAt = START + 14, unit = MaintenanceUnit.Sessions)),
        ),
        steamAnimation = true,
        steamOnControl = true,
        steamStrength = 150,
        editorLanes = false,
        remoteOnStart = true,
        ringStart = false,
        dialToggles = false,
        pumpBurstSec = 6,
        hose = hose,
        balloons = listOf(balloon),
        manualBalloonId = "b-large",
        deletedBalloons = listOf(Tombstone("b-gone", START + 15)),
        usageLog = true,
        designVersion = 2,
        tutorial = TutorialSettings(
            offerPending = true, step = "Save", returnAddress = VOLCANO, section = "Settings", balloonIds = listOf("b-tour"), workflowId = "w-tour",
        ),
    )

    /** Every type of step, with every field and every heat mode. */
    val steps = listOf(
        WorkflowStep.SetTarget(181.5, waitUntilReached = false),
        WorkflowStep.Heater(on = true),
        WorkflowStep.Wait(12),
        WorkflowStep.Pump(20, during = listOf(TimedTarget(5, 185.0), TimedTarget(15, 190.5))),
        WorkflowStep.SetHeatMode(HeatMode.Normal),
        WorkflowStep.SetHeatMode(HeatMode.Boost),
        WorkflowStep.SetHeatMode(HeatMode.SuperBoost),
        WorkflowStep.SetHeatMode(HeatMode.Off),
        WorkflowStep.Notify("Gleich fertig"),
        WorkflowStep.Repeat(steps = 2, times = 3),
        WorkflowStep.FillBalloon("b-large", "Groß 🎈", 27_675, during = listOf(TimedTarget(9, 192.0))),
        WorkflowStep.WaitForTap("Ballon wechseln"),
    )

    val fullWorkflow = Workflow(
        id = "w-full", name = "Alles „auf einmal“", model = DeviceModel.VolcanoHybrid, steps = steps, heaterOffAtEnd = false, favorite = true,
        lock = WorkflowLock.Full, runCount = 14, lastRunAt = START + 20, changedAt = START + 25, contentAt = START + 23, favoriteAt = START + 24,
        lockAt = START + 22, replaced = listOf(START + 21, START + 20),
    )

    val workflows = listOf(
        fullWorkflow,
        Workflow("w-lock", "Venty", DeviceModel.Venty, listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Wait(120)), lock = WorkflowLock.Delete),
        // The own version of an example, which a new installation has under the same id
        Workflow("default-volcano-stairs", "Meine Treppe", null, listOf(WorkflowStep.SetTarget(200.0)), runCount = 3),
        // From an app newer than 1.0.0: kept as it is, never run
        Workflow(
            "w-newer", "Von morgen", null,
            listOf(WorkflowStep.Unknown(JsonObject(mapOf("type" to JsonPrimitive("step-of-a-newer-app"), "level" to JsonPrimitive(3))))),
        ),
    )

    val deletedWorkflows = listOf(Tombstone("w-gone", NOW, known = listOf(START + 30, START + 29)))

    /** All kinds of events and all codes of a failure. */
    private val events = listOf(
        SessionEvent(1, EventKind.Connected),
        SessionEvent(5_000, EventKind.RunStart, number = 12, text = "Alles „auf einmal“"),
        SessionEvent(5_010, EventKind.StepStart, number = 0, step = WorkflowStep.SetTarget(181.5, waitUntilReached = false)),
        SessionEvent(5_020, EventKind.TargetSent, celsius = 181.5, number = 5, ms = 40),
        SessionEvent(5_300, EventKind.TargetConfirmed, celsius = 181.5, number = 1, ms = 280),
        SessionEvent(5_310, EventKind.TargetMismatch, celsius = 181.5, number = 1, reported = 170.0),
        SessionEvent(5_320, EventKind.TargetRetry, celsius = 181.5, number = 2),
        SessionEvent(5_330, EventKind.TargetGaveUp, celsius = 181.5, reported = 170.0),
        SessionEvent(5_340, EventKind.TargetOverridden, celsius = 181.5, reported = 175.0),
        SessionEvent(5_350, EventKind.TargetStillSet, celsius = 181.5, ms = 2_100),
        SessionEvent(5_360, EventKind.TargetReverted, celsius = 181.5, reported = 170.0),
        SessionEvent(6_000, EventKind.Pause),
        SessionEvent(7_000, EventKind.Resume),
        SessionEvent(7_100, EventKind.TapContinue),
        SessionEvent(7_200, EventKind.TickGap, ms = 4_321),
        SessionEvent(7_300, EventKind.ManualTarget, celsius = 185.0),
        SessionEvent(7_400, EventKind.ManualHeater, number = 1),
        SessionEvent(7_500, EventKind.ManualPump, number = 0),
        SessionEvent(7_600, EventKind.DeviceTarget, celsius = 185.0),
        SessionEvent(7_700, EventKind.DeviceHeater, number = 1),
        SessionEvent(7_800, EventKind.DevicePump, number = 1),
        SessionEvent(7_900, EventKind.BleWrite, text = "Target temp 3a 07 00 00"),
        SessionEvent(8_000, EventKind.RunFinished, text = "Venty"),
        SessionEvent(8_100, EventKind.RunCancelled, text = "Venty"),
        SessionEvent(9_000, EventKind.RunFailed, text = "Disconnected", failure = RunFailureCode.Disconnected),
        SessionEvent(9_001, EventKind.RunFailed, celsius = 190.5, text = "HeatTimeout(celsius=190.5)", failure = RunFailureCode.HeatTimeout),
        SessionEvent(9_002, EventKind.RunFailed, text = "UnknownStep", failure = RunFailureCode.UnknownStep),
        SessionEvent(9_003, EventKind.RunFailed, celsius = 185.0, number = 3, reported = 190.0, text = "AboveLimit", failure = RunFailureCode.AboveLimit),
        SessionEvent(9_004, EventKind.RunFailed, text = "SafetyOff", failure = RunFailureCode.SafetyOff),
        SessionEvent(9_005, EventKind.RunFailed, text = "HeaterStaysOff", failure = RunFailureCode.HeaterStaysOff),
        SessionEvent(9_006, EventKind.RunFailed, text = "TooManySteps", failure = RunFailureCode.TooManySteps),
        SessionEvent(9_007, EventKind.RunFailed, text = "HoseIdle", failure = RunFailureCode.HoseIdle),
        SessionEvent(9_008, EventKind.RunFailed, text = "HeaterOffInWait", failure = RunFailureCode.HeaterOffInWait),
        SessionEvent(9_009, EventKind.RunFailed, text = "HeaterSwitchedOff", failure = RunFailureCode.HeaterSwitchedOff),
        SessionEvent(9_100, EventKind.Error, text = "write failed"),
        SessionEvent(600_000, EventKind.Disconnected),
    )

    /** Two targets that are the same whole degree in °C, as set in °F. */
    val volcanoCurve = Session(
        id = "s-volcano", address = VOLCANO, label = "Küche", model = DeviceModel.VolcanoHybrid, startedAt = START, endedAt = START + 600_000,
        samples = listOf(
            Sample(0, 21.5, 181.7, heater = true),
            Sample(60, 181.0, 181.7, heater = true, pump = true),
            Sample(90, 180.5, 182.2, heater = true),
            Sample(200, 183.0, 182.2, heater = true, pump = true),
            Sample(230, 182.0, 182.2),
            Sample(600, 90.0, 182.2),
        ),
        markers = listOf(
            SessionMarker(5, "Alles „auf einmal“", 0, WorkflowStep.SetTarget(181.5, waitUntilReached = false), runStart = true),
            SessionMarker(60, "Alles „auf einmal“", 3, WorkflowStep.Pump(20, during = listOf(TimedTarget(5, 185.0))), runStart = false),
            SessionMarker(200, "Venty", 0, WorkflowStep.WaitForTap("Ballon wechseln")),
        ),
        hits = listOf(61, 205),
        events = events,
    )

    /** The Venty reports no current temperature. The curve covers only the first part, see [ventySummary]. */
    val ventyCurve = Session(
        id = "s-venty", address = VENTY, label = "Venty", model = DeviceModel.Venty, startedAt = START + DAY, endedAt = START + DAY + 120_000,
        samples = listOf(Sample(0, null, 190.0, heater = true), Sample(120, null, 190.0, heater = true)),
    )

    /** Not in the index: 1.0.0 could not read its file and noted it, to try again at the next start. */
    val unreadCurve = Session(
        id = "s-unread", address = VOLCANO, label = "Küche", model = DeviceModel.VolcanoHybrid, startedAt = START - 3 * DAY, endedAt = START - 3 * DAY + 60_000,
        samples = listOf(Sample(0, 170.0, 170.0, heater = true), Sample(60, 170.0, 170.0)),
    )

    val volcanoSummary = SessionSummary(
        id = "s-volcano", address = VOLCANO, label = "Küche", model = DeviceModel.VolcanoHybrid, startedAt = START, endedAt = START + 600_000,
        stats = SessionStats(
            durationSec = 600, heatingSec = 230, pumpSec = 60, pumpPhases = 2, avgTemp = 141.5, maxTemp = 183.0, maxTarget = 182.2,
            workflows = listOf("Alles „auf einmal“", "Venty"),
            targetSeconds = mapOf("182" to 230), exactTargetSeconds = mapOf("181.7" to 90, "182.2" to 140),
            workflowRuns = mapOf("Alles „auf einmal“" to 1, "Venty" to 1),
            hourSeconds = mapOf("1-18" to 230), dayHourSeconds = mapOf("2030-1-7-18" to 230), hits = 2,
        ),
        hasCurve = true, note = "Zitrus, sehr mild", rating = 4, changedAt = START + 47, noteAt = START + 45, ratingAt = START + 44,
        replaced = listOf(START + 43, START + 42),
    )

    val ventySummary = SessionSummary(
        id = "s-venty", address = VENTY, label = "Venty", model = DeviceModel.Venty, startedAt = START + DAY, endedAt = START + DAY + 180_000,
        stats = SessionStats(
            durationSec = 180, heatingSec = 180, pumpSec = 0, pumpPhases = 0, maxTarget = 190.0, targetSeconds = mapOf("190" to 180),
            hourSeconds = mapOf("2-18" to 180), dayHourSeconds = mapOf("2030-1-8-18" to 180),
        ),
        hasCurve = true, curveUntil = START + DAY + 120_000,
    )

    val summaryWithoutCurve = SessionSummary(
        id = "s-old", address = OTHER, label = "Altes Gerät", model = DeviceModel.Unknown, startedAt = START - 2 * DAY, endedAt = START - 2 * DAY + 90_000,
        stats = SessionStats(durationSec = 90, heatingSec = 90, pumpSec = 0, pumpPhases = 0), hasCurve = false, rating = 1,
    )

    /** Newest first. */
    val summaries = listOf(ventySummary, volcanoSummary, summaryWithoutCurve)

    val deletedSessions = listOf(Tombstone("s-gone", NOW, known = listOf(START + 50, START + 49), until = START + 60))

    val usage = UsageStats(
        // Midnight, the app stores only the day
        since = 1_893_974_400_000, firstVersion = "1.0.0",
        screens = mapOf("screen.history" to ScreenUsage(opens = 5, totalMs = 60_000, quickExits = 1)),
        actions = mapOf("target.dial" to 42, "pump.burst" to 3),
        settings = mapOf("theme.mode" to SettingUsage(changes = 2, lastValue = "Dark")),
    )
}
