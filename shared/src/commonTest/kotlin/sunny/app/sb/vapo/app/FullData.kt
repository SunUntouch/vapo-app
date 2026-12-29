package sunny.app.sb.vapo.app

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.DESIGN_VERSION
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
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.usage.ScreenUsage
import sunny.app.sb.vapo.usage.SettingUsage
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * One value of every kind of data the app stores, none of them a default: a field that gets lost shows as its default.
 * [unset] finds the fields still missing here, so [BackupRoundTripTest] fails for a field added later until it is listed
 * here and carried over.
 */
internal object FullData {
    const val VOLCANO = "AA:BB:CC:DD:EE:01"
    const val VENTY = "AA:BB:CC:DD:EE:02"
    private const val DAY = 86_400_000L
    private const val START = 1_796_000_000_000L

    val settings = AppSettings(
        theme = ThemeSettings(
            mode = ThemeMode.Dark, pureBlack = true, dynamicColor = true, highContrast = true, primary = "#102030",
            secondary = "#203040", tertiary = "#304050", cornerRadius = 4, fontScale = 1.2f,
        ),
        language = AppLanguage.German,
        tempUnit = TempUnitSetting.Fahrenheit,
        quickTemps = listOf(176.7, 199.5),
        keepScreenOn = false,
        screenOn = ScreenOnMode.Active,
        readyNotification = true,
        readyQuietSec = 9,
        history = HistorySettings(
            showCurrent = false, showTarget = false, showPump = false, showHeater = false, showMarkers = false, smoothCurrent = false,
            smoothTarget = false, stats = setOf(HistoryStat.Max), showCard = false, cardMinutes = 5, defaultMinutes = 0, keepCurves = 300, curveLimitLost = true,
            runLog = true, compareColors = CompareColors.entries.last(), compareColor = "#405060", compareGroup = CompareGroup.Month,
        ),
        recordStopOnHeaterOff = true,
        keepAlive = true,
        knownDevices = listOf(
            KnownDevice(
                VOLCANO, "S&B VOLCANO H", DeviceModel.VolcanoHybrid, customName = "Küche", badgeIcon = BadgeIcon.Leaf, badgeColor = "#506070",
                lastConnectedAt = START, lastBatteryPercent = 77,
            ),
        ),
        demoDevices = true,
        voiceControl = true,
        launcherShortcuts = true,
        notifyWorkflowEnd = true,
        notifyWorkflowHints = true,
        notifyConnectionLost = true,
        heatProgressNotification = true,
        safety = SafetySettings(maxTargetOn = true, maxTargetC = mapOf(VOLCANO to 190.0), heatWarnOn = true, heatWarnMin = 20, heatOffAfterWarn = true, heatOffGraceMin = 3),
        autoBackup = AutoBackupSettings(
            enabled = true, folderUri = "content://old/tree/x", folderName = "Vapo", keep = 30, lastAt = START, lastHash = 5, lastSize = 6, lastError = "old",
            sync = HistorySyncSettings(
                enabled = true, since = START, otherSince = START, oldMarkers = listOf(Tombstone("old", START)),
                firstDone = true, lastAt = START, lastFileAt = START, lastChangeAt = START,
                lastChange = SyncResult(SyncCount(1, 2, 3), SyncCount(4, 5, 6), balloonsAdded = 1), lastError = "old",
                skipped = SkippedFile("vapo-desktop-backup-2026-12-01.json", SkipReason.entries.last()),
            ),
        ),
        workflowSort = WorkflowSort.Usage,
        workflowSortDescending = true,
        workflowFoldOthers = false,
        workflowListView = WorkflowListView.Grouped,
        widgetStyle = WidgetStyle.Custom,
        widgetOpacity = 40,
        widgetColor = "#607080",
        widgetListMode = WidgetListMode.Grid,
        widgetHidden = mapOf("7" to setOf("w-full")),
        widgetShowFavorites = false,
        widgetSpacing = WidgetSpacing.Airy,
        widgetColorByFunction = true,
        widgetFunctionColors = WidgetFunctionColors("#111111", "#222222", "#333333", "#444444", "#555555"),
        widgetDevices = mapOf("7" to VOLCANO),
        waitReminder = true,
        waitReminderIntervalSec = 45,
        waitReminderWatch = true,
        recordLongPauseAsTap = true,
        recordLongPauseSec = 90,
        controlTab = ControlTab.Hose,
        maintenanceReminders = true,
        maintenance = mapOf(
            VOLCANO to listOf(MaintenanceTask("m1", "Siebe", every = 12, doneAt = START, notifiedAt = START + 1, unit = MaintenanceUnit.Days)),
        ),
        steamAnimation = true,
        steamOnControl = true,
        steamStrength = 150,
        editorLanes = false,
        remoteOnStart = true,
        ringStart = false,
        dialToggles = false,
        pumpBurstSec = 6,
        hose = HoseSettings(
            enabled = true, hitSeconds = 11, stairs = true, stairStepC = 3, stairEvery = 2, stairMaxC = 205.0, idleOff = true, idleMinutes = 6,
        ),
        balloons = listOf(BalloonProfile("b1", "Groß", measurementsMs = listOf(30_500, 31_000), stopPercent = 90)),
        manualBalloonId = "b1",
        deletedBalloons = listOf(Tombstone("b-gone", START)),
        usageLog = true,
        designVersion = DESIGN_VERSION,
        tutorial = TutorialSettings(offerPending = true, step = "Save", returnAddress = VOLCANO, section = "Settings", balloonIds = listOf("b9"), workflowId = "w9"),
    )

    /** Every step type with every field. */
    private val steps = listOf(
        WorkflowStep.SetTarget(181.5, waitUntilReached = false),
        WorkflowStep.Heater(on = true),
        WorkflowStep.Wait(12),
        WorkflowStep.Pump(20, during = listOf(TimedTarget(5, 185.0))),
        WorkflowStep.SetHeatMode(HeatMode.SuperBoost),
        WorkflowStep.Notify("Fertig"),
        WorkflowStep.Repeat(steps = 2, times = 3),
        WorkflowStep.FillBalloon("b1", "Groß", 27_675, during = listOf(TimedTarget(9, 190.0))),
        WorkflowStep.WaitForTap("Ballon wechseln"),
    )

    val workflows = listOf(
        Workflow(
            "w-full", "Alles", DeviceModel.VolcanoHybrid, steps, heaterOffAtEnd = false, favorite = true, lock = WorkflowLock.Full,
            runCount = 14, lastRunAt = START, changedAt = START + 5, contentAt = START + 3, favoriteAt = START + 4, lockAt = START + 2, replaced = listOf(START),
        ),
        // The own version of an example, which a new installation has under the same id
        Workflow("default-volcano-stairs", "Meine Treppe", DeviceModel.VolcanoHybrid, listOf(WorkflowStep.SetTarget(200.0)), runCount = 3),
    )

    val curves = listOf(
        session("s-new", 3),
        session("s-old", 2),
    )

    /** With a note and rating; the oldest one has lost its curve to the limit. */
    val summaries = curves.map { it.summary().copy(note = "Zitrus", rating = 4, changedAt = START + 7, noteAt = START + 5, ratingAt = START + 4, replaced = listOf(START + 6)) }
        // The curve of the last one covers only its first part
        .let { all -> all.dropLast(1) + all.last().let { it.copy(endedAt = it.endedAt + 60_000, curveUntil = it.endedAt) } } +
        session("s-without-curve", 1).summary().copy(hasCurve = false)

    private fun session(id: String, day: Int) = Session(
        id = id, address = VOLCANO, label = "Küche", model = DeviceModel.VolcanoHybrid,
        startedAt = START + day * DAY, endedAt = START + day * DAY + 90_000,
        samples = listOf(
            Sample(0, 20.5, 180.0, heater = true, pump = true), Sample(60, 179.5, 180.0, heater = true), Sample(90, 180.0, 185.0), Sample(100, 180.0, 181.7, heater = true), Sample(110, 180.0, 181.7),
        ),
        markers = listOf(SessionMarker(1, "Alles", 0, steps[0], runStart = true)),
        hits = listOf(40),
        events = listOf(
            SessionEvent(
                5, EventKind.TargetMismatch, celsius = 180.0, number = 2, reported = 170.0, ms = 400, text = "x", step = steps[0],
                failure = RunFailureCode.HeatTimeout,
            ),
        ),
    )

    val usage = UsageStats(
        // A day, as the app stores it since #143 (UsageTrackerTest covers older files)
        since = epochOfDate(2026, 12, 1), firstVersion = "0.44.0", screens = mapOf("screen.history" to ScreenUsage(5, 60_000, 1)),
        actions = mapOf("target.dial" to 42), settings = mapOf("theme.mode" to SettingUsage(2, "Dark")),
    )

    fun <T> json(serializer: KSerializer<T>, value: T): JsonObject = VapoJson.encodeToJsonElement(serializer, value) as JsonObject

    /**
     * All fields and subclasses that can occur in a [backup] (as "Class.field") and have nothing but their default there.
     * Found by the serializers, so a field added anywhere, also inside a workflow step, is in the result by itself.
     */
    fun unset(backup: Backup): Set<String> {
        val all = mutableSetOf<String>()
        val set = mutableSetOf<String>()
        fields(Backup.serializer().descriptor, all)
        collect(Backup.serializer().descriptor, withoutDefaults.encodeToJsonElement(Backup.serializer(), backup), set)
        return all - set
    }

    /** Leaves out each field that has its default value. */
    private val withoutDefaults = Json(from = VapoJson) { encodeDefaults = false }

    private fun nameOf(type: SerialDescriptor) = type.serialName.removeSuffix("?").substringAfterLast('.')

    /** The subclasses of a sealed class by the name in the JSON; the step of a newer app is no type of its own there. */
    private fun subclasses(type: SerialDescriptor) =
        type.getElementDescriptor(1).let { all -> all.elementNames.zip(all.elementDescriptors).toMap() - "unknown" }

    private fun fields(type: SerialDescriptor, into: MutableSet<String>, seen: MutableSet<String> = mutableSetOf()) {
        when (type.kind) {
            StructureKind.LIST, StructureKind.MAP -> type.elementDescriptors.forEach { fields(it, into, seen) }
            PolymorphicKind.SEALED -> for ((name, sub) in subclasses(type))
            {
                into += name
                fields(sub, into, seen)
            }
            StructureKind.CLASS, StructureKind.OBJECT -> if (seen.add(nameOf(type)))
                for (i in 0 until type.elementsCount)
                {
                    into += "${nameOf(type)}.${type.getElementName(i)}"
                    fields(type.getElementDescriptor(i), into, seen)
                }
            else -> Unit
        }
    }

    private fun collect(type: SerialDescriptor, value: JsonElement, into: MutableSet<String>) {
        when (value) {
            is JsonArray -> value.forEach { collect(type.getElementDescriptor(0), it, into) }
            is JsonObject -> when (type.kind) {
                StructureKind.MAP -> value.values.forEach { collect(type.getElementDescriptor(1), it, into) }
                PolymorphicKind.SEALED -> {
                    val name = value.getValue("type").jsonPrimitive.content
                    into += name
                    collect(subclasses(type).getValue(name), value, into)
                }
                else -> for ((name, field) in value)
                {
                    val index = type.getElementIndex(name)
                    if (index < 0)
                        continue // the "type" of a subclass
                    into += "${nameOf(type)}.$name"
                    collect(type.getElementDescriptor(index), field, into)
                }
            }
            else -> Unit
        }
    }
}
