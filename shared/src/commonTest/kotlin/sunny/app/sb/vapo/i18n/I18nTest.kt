package sunny.app.sb.vapo.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.InfoValue
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunFailureCode
import sunny.app.sb.vapo.history.RunLog
import sunny.app.sb.vapo.history.SessionEvent
import sunny.app.sb.vapo.history.toSessionEvents
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.util.fmt1
import sunny.app.sb.vapo.util.fmtShort
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe

/** Localization: language selection, number formats and that both languages produce real text. */
class I18nTest {

    @Test
    fun languageSelection() {
        assertEquals(De, stringsFor(AppLanguage.System, "de"))
        assertEquals(De, stringsFor(AppLanguage.System, "DE"))
        assertEquals(En, stringsFor(AppLanguage.System, "en"))
        assertEquals(En, stringsFor(AppLanguage.System, "fr")) // fallback English
        assertEquals(En, stringsFor(AppLanguage.English, "de"))
        assertEquals(De, stringsFor(AppLanguage.German, "en"))
    }

    @Test
    fun numberFormats() {
        assertEquals("185.3", 185.25.fmt1())
        assertEquals("185,0", 185.0.fmt1(','))
        assertEquals("185", 185.0.fmtShort(','))
        assertEquals("185,5", 185.5.fmtShort(','))
        assertEquals("-0.5", (-0.5).fmt1())
        assertEquals("2:05", formatDuration(125))
        assertEquals("73.0\u202F°C", En.temp(73.0))
        assertEquals("73,0\u202F°C", De.temp(73.0))
        assertEquals("–\u202F°C", De.temp(null))
        assertEquals("1\u202Fh 05\u202Fmin", En.infoValue(InfoValue.Minutes(65)))
        assertEquals("aus", De.infoValue(InfoValue.Flag(false)))
    }

    /** "1 entries" and "(1 steps)" (inbox/vapo-app#150). */
    @Test
    fun oneThingIsNamedInTheSingular() {
        val saved = AppMessage.BackupSaved(sessions = 1, workflows = 1, balloons = 1)
        val merged = AppMessage.BackupMerged(sessions = 1, workflows = 1, balloons = 1)
        val start = SessionEvent(0, EventKind.RunStart, number = 1, text = "W")
        fun texts(s: Strings) = listOf(
            s.runLogTitle(1), s.message(saved), s.message(merged), s.restoreContents("1.1.", 1, 1, 1), s.event(start, TempUnit.Celsius, null),
            s.maintenanceProgress(MaintenanceUnit.Days, "1", 1), s.maintenanceDueText(MaintenanceUnit.Days, "1"),
            s.maintenanceProgress(MaintenanceUnit.Sessions, "1", 1), s.maintenanceDueText(MaintenanceUnit.Sessions, "1"), s.logSummary(1, 1),
        )
        val plural = Regex("entries|steps|sessions|workflows|balloons|days|Einträge|Schritte|Sitzungen|Abläufe|Ballons|Tage")
        for (s in listOf(En, De))
            assertEquals(emptyList(), texts(s).filter { plural.containsMatchIn(it) })
        assertEquals("Run log (0 entries)", En.runLogTitle(0))
        assertEquals("Backup gespeichert: 2 Sitzungen, 0 Abläufe, 1 Ballon.", De.message(AppMessage.BackupSaved(sessions = 2, workflows = 0, balloons = 1)))
    }

    @Test
    fun hoursFollowTheClockRule() {
        try {
            assertEquals(listOf("00:00", "13:00", "00:00"), listOf(0, 13, 24).map(::formatHour))
            assertEquals(listOf("0", "6", "18"), listOf(0, 6, 18).map(::formatHourShort))
            TimeFormat.use24Hour = false
            assertEquals(listOf("12 AM", "6 AM", "12 PM", "6 PM"), listOf(0, 6, 12, 18).map(::formatHourShort))
            assertEquals(formatTimeOfDay(epochOfDate(2026, 11, 3) + 21 * 3_600_000L), formatHour(21))
        } finally {
            TimeFormat.use24Hour = true
        }
    }

    @Test
    fun stepsAreDescribedInBothLanguages() {
        assertEquals("Heat to 185.5\u202F°C", WorkflowStep.SetTarget(185.5).describe(En))
        assertEquals("Auf 185,5\u202F°C aufheizen", WorkflowStep.SetTarget(185.5).describe(De))
        assertEquals("Pump 30\u202Fs", WorkflowStep.Pump(30).describe(En))
        assertEquals("30\u202Fs pumpen", WorkflowStep.Pump(30).describe(De))
        assertEquals("25\u202Fs pumpen · nach 10\u202Fs → 200\u202F°C", WorkflowStep.Pump(25, listOf(TimedTarget(10, 200.0))).describe(De))
        assertEquals("Pump 25\u202Fs · after 10\u202Fs → 392\u202F°F", WorkflowStep.Pump(25, listOf(TimedTarget(10, 200.0))).describe(En, TempUnit.Fahrenheit))
    }

    @Test
    fun typedCoreValuesBecomeText() {
        assertEquals("Connection failed: GATT 133", En.message(AppMessage.ConnectFailed("GATT 133")))
        assertEquals(
            "✗ Test: Venty unterstützt nicht: Pumpe",
            De.failed("Test", RunFailure.Unsupported(DeviceModel.Venty, setOf(Capability.Pump))),
        )
        assertEquals("✗ Test: 190\u202F°C not reached (timeout)", En.failed("Test", RunFailure.HeatTimeout(190.0)))
    }

    /** Why the safety limit does not allow a boost mode or an offset (inbox/vapo-app#135). */
    @Test
    fun refusedByTheLimitSaysWhy() {
        val mode = LimitRefusal(HeatMode.SuperBoost, coolestC = 238.0, limitC = 200.0)
        val why = "Superboost refused: with your offsets it would heat to at least 238\u202F°C, above your limit of 200\u202F°C. Choose smaller offsets."
        val warum = "Superboost abgelehnt: Mit deinen Aufschlägen würde er auf mindestens 238\u202F°C heizen, deine Grenze ist 200\u202F°C. Wähle kleinere Aufschläge."
        assertEquals(why, En.message(AppMessage.LimitRefused(mode)))
        assertEquals("„X“ nicht gestartet. $warum", De.message(AppMessage.LimitRefused(mode, "X")))
        assertEquals("✗ X: $why", En.failed("X", RunFailure.AboveLimit(mode)))
        assertEquals(
            "Aufschlag abgelehnt: Damit würde Superboost auf mindestens 238\u202F°C heizen, deine Grenze ist 200\u202F°C.",
            De.message(AppMessage.LimitRefused(mode.copy(byOffset = true))),
        )
        assertEquals(
            "Back to normal: with your offsets Superboost would heat to at least 238\u202F°C, above your limit of 200\u202F°C.",
            En.message(AppMessage.BoostEnded(mode)),
        )
        val log = RunLog().also { it.addLimit(LimitRefusal.LOG_LEFT, mode) }.drain().toSessionEvents(0).single()
        assertEquals("Sicherheitsgrenze 200\u202F°C: Superboost beendet, er würde auf mindestens 238\u202F°C heizen", De.event(log, TempUnit.Celsius, null))
    }

    /** The run log names the reason in the language and unit of now, also for entries stored as text (inbox/vapo-app#147). */
    @Test
    fun failedRunsAreExplainedInTheLog() {
        fun log(text: String, celsius: Double? = null, failure: RunFailureCode? = null) =
            SessionEvent(0, EventKind.RunFailed, celsius = celsius, text = text, failure = failure)
        val timeout = log("HeatTimeout(celsius=180.0)", 180.0, RunFailureCode.HeatTimeout)
        assertEquals("Ablauf fehlgeschlagen: 180\u202F°C nicht erreicht (Zeitüberschreitung)", De.event(timeout, TempUnit.Celsius, null))
        assertEquals("Workflow failed: 356\u202F°F not reached (timeout)", En.event(timeout, TempUnit.Fahrenheit, null))
        assertEquals(De.event(timeout, TempUnit.Celsius, null), De.event(log("HeatTimeout(celsius=180.0)"), TempUnit.Celsius, null))
        assertEquals("Ablauf fehlgeschlagen: Verbindung getrennt", De.event(log("Disconnected"), TempUnit.Celsius, null))
        assertEquals("Ablauf fehlgeschlagen: GATT 133", De.event(log("GATT 133"), TempUnit.Celsius, null))
        val refusal = RunFailure.AboveLimit(LimitRefusal(HeatMode.Boost, coolestC = 130.0, limitC = 120.0))
        val refused = RunLog().also { it.addFailure(refusal) }.drain().toSessionEvents(0).single()
        assertEquals("Ablauf fehlgeschlagen: " + De.failure(refusal, TempUnit.Celsius), De.event(refused, TempUnit.Celsius, null))
        // Entries without a reason do not grow by the new field, and the code survives storing
        assertFalse("failure" in VapoJson.encodeToString(SessionEvent.serializer(), SessionEvent(0, EventKind.Pause)))
        assertEquals(timeout, VapoJson.decodeFromString(SessionEvent.serializer(), VapoJson.encodeToString(SessionEvent.serializer(), timeout)))
    }

    @Test
    fun fahrenheitDisplay() {
        val f = TempUnit.Fahrenheit
        assertEquals(356.0, f.fromC(180.0), 1e-9)
        assertEquals(180.0, f.toC(356.0), 1e-9)
        assertEquals(18.0, f.deltaFromC(10.0), 1e-9) // boost offset +10 °C = +18 °F
        assertEquals("365.0\u202F°F", En.temp(185.0, f))
        assertEquals("–\u202F°F", De.temp(null, f))
        assertEquals("Heat to 365\u202F°F", WorkflowStep.SetTarget(185.0).describe(En, f))
        assertEquals("Auf 185\u202F°C stellen", WorkflowStep.SetTarget(185.0, false).describe(De))
        assertEquals("✗ X: 374\u202F°F not reached (timeout)", En.failed("X", RunFailure.HeatTimeout(190.0), f))
        // "Like device" follows the device display, °C without a device
        assertEquals(f, TempUnit.resolve(TempUnitSetting.Device, deviceFahrenheit = true))
        assertEquals(TempUnit.Celsius, TempUnit.resolve(TempUnitSetting.Device, deviceFahrenheit = null))
        assertEquals(f, TempUnit.resolve(TempUnitSetting.Fahrenheit, deviceFahrenheit = false))
        // A value entered in °F survives the round trip through the stored °C
        assertEquals(350, f.fromC(f.toC(350.0)).let { kotlin.math.round(it).toInt() })
    }

    /** Every text of both languages is non-blank, and the two languages really differ. */
    @Test
    fun bothLanguagesAreComplete() {
        for (s in listOf(En, De)) {
            val samples = listOf(
                s.tabDevice, s.scanHint, s.recordButton, s.heaterOffAtEndTitle, s.materialYouHint, s.bleRaw,
                s.recording("0:10", 2), s.stepCount(1), s.devicesFound(3), s.recordingName(DeviceModel.Venty),
                s.modelName(DeviceModel.Unknown), s.describeAll(),
            ) + DefaultWorkflows.all(s).map { it.name }
            samples.forEach { assertTrue(it.isNotBlank(), "blank text in ${s::class.simpleName}") }
        }
        assertTrue(En.heaterOffAtEndTitle != De.heaterOffAtEndTitle)
        assertEquals("Balloon stairs", DefaultWorkflows.all(En).first().name)
        assertEquals("Ballon-Treppe", DefaultWorkflows.all(De).first().name)
    }

    private fun Strings.describeAll() = listOf(
        WorkflowStep.Heater(true), WorkflowStep.Wait(5), WorkflowStep.Notify("x"),
        WorkflowStep.SetHeatMode(HeatMode.SuperBoost), WorkflowStep.SetHeatMode(HeatMode.Normal),
    ).joinToString { it.describe(this) }
}
