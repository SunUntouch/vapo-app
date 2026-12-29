package sunny.app.sb.vapo.manual

import java.io.File
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.suggestedMaintenance
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/*
 * Writes the app's data files (settings, workflows, balloons, sessions) filled with demo data, one
 * folder per language. tools/store_screenshots.py copies them into the app on an emulator, so the
 * pictures taken there show the same sessions as the rendered ones and never anybody's real devices.
 * Everything is stored by the app's own repositories: a changed file format needs no change here.
 *
 * Run: ./gradlew :shared:exportDemoData   (into shared/build/demo-data/<de|en>/)
 */

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

/** Time for the repositories to load and store everything (virtual, see [ManualApp]). */
private const val STORE_MS = 60_000L

fun main(args: Array<String>) {
    val outDir = File(args.firstOrNull() ?: "build/demo-data")
    for (language in listOf(AppLanguage.German, AppLanguage.English)) {
        val folder = File(outDir, if (language == AppLanguage.German) "de" else "en")
        folder.deleteRecursively()
        folder.mkdirs()
        val app = ManualApp(language)
        try {
            app.fill()
            app.store.files.forEach { (name, content) -> File(folder, name).writeText(content) }
            println("wrote ${app.store.files.size} files to $folder")
        } finally {
            app.close()
        }
    }
    // The app scopes are cancelled, but the library's threads may linger
    kotlin.system.exitProcess(0)
}

/** Loads the app and stores the demo data in it. */
private fun ManualApp.fill() {
    val now = currentTimeMillis()
    val balloon = BalloonProfile(id = "demo-balloon-standard", name = "Standard", measurementsMs = listOf(41_500, 42_000, 41_000))
    start { it.withDemoDevices(this, now).copy(balloons = listOf(balloon), manualBalloonId = balloon.id) }
    // Saving a stored workflow keeps its number of starts, so the example comes back as a new one that was started
    val stairs = workflows.workflows.value.first { it.id == "default-volcano-stairs" }
    workflows.delete(stairs.id)
    workflows.save(stairs.copy(id = "demo-stairs", favorite = true, runCount = 14, lastRunAt = localTime(now, 0, 17, 5)))
    demoWorkflows(balloon, now).forEach(workflows::save)
    sessions.addDemoSessions(now, strings, stairs, pick("Zitronig, sehr mild", "Lemony, very smooth"))
    // Storing goes through the app scope; the settings wait a moment for further changes before they write
    scope.launch { sessions.load() }
    advance(STORE_MS)
}

/** The demo devices as remembered devices (the app itself never remembers them) and everything on that a picture shows. */
private fun AppSettings.withDemoDevices(app: ManualApp, now: Long): AppSettings = copy(
    knownDevices = listOf(
        KnownDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, DeviceModel.VolcanoHybrid, lastConnectedAt = now - HOUR),
        KnownDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, DeviceModel.Venty, lastConnectedAt = now - 21 * HOUR, lastBatteryPercent = 64),
    ),
    maintenance = mapOf(DemoBlePlatform.VOLCANO_ADDRESS to suggestedMaintenance(DeviceModel.VolcanoHybrid, app.strings, now - DAY)),
    usageLog = false,
)

/** Own workflows beside the examples, so that the list and the favorites look like in everyday use. */
@Suppress("MagicNumber") // contents of the workflows
private fun ManualApp.demoWorkflows(balloon: BalloonProfile, now: Long): List<Workflow> = listOf(
    Workflow(
        id = "demo-evening",
        name = pick("Feierabend-Ballon", "Evening balloon"),
        model = DeviceModel.VolcanoHybrid,
        steps = listOf(
            WorkflowStep.SetTarget(185.0),
            WorkflowStep.FillBalloon(balloon.id, balloon.name, balloon.fillMs),
            WorkflowStep.WaitForTap(pick("Ballon wechseln", "Change the balloon")),
            WorkflowStep.SetTarget(195.0),
            WorkflowStep.FillBalloon(balloon.id, balloon.name, balloon.fillMs),
        ),
        favorite = true, runCount = 9, lastRunAt = localTime(now, 1, 19, 0),
    ),
    Workflow(
        id = "demo-gentle",
        name = pick("Sanfter Start", "Gentle start"),
        model = DeviceModel.VolcanoHybrid,
        steps = listOf(
            WorkflowStep.SetTarget(165.0),
            WorkflowStep.Wait(60),
            WorkflowStep.SetTarget(175.0),
            WorkflowStep.Pump(20),
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Pump(20),
        ),
        favorite = true, runCount = 5, lastRunAt = localTime(now, 3, 21, 21),
    ),
    Workflow(
        id = "demo-hose",
        name = pick("Schlauch-Runde", "Hose round"),
        model = DeviceModel.VolcanoHybrid,
        steps = listOf(
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Pump(12),
            WorkflowStep.Wait(30),
            WorkflowStep.Repeat(steps = 2, times = 4),
            WorkflowStep.SetTarget(190.0),
            WorkflowStep.Pump(15),
        ),
        runCount = 3, lastRunAt = localTime(now, 6, 20, 42),
    ),
)

private fun ManualApp.pick(german: String, english: String) = if (language == AppLanguage.German) german else english
