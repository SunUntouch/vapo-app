package sunny.app.sb.vapo.app

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.VentyDevice
import sunny.app.sb.vapo.device.VolcanoDevice
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.testing.TestDevice
import sunny.app.sb.vapo.workflow.MAX_PLAN_STEPS
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.duringTargets
import sunny.app.sb.vapo.workflow.executionPlan

/**
 * Files for the import that are damaged at random (inbox/vapo-app#173): cut off, with parts missing, twice or exchanged, and with
 * absurd values. None may end the app, and nothing that is accepted may touch the safety limits.
 *
 * They are made from the files of the app 1.0.0. The rounds are always the same: a failure names the file and the round, and
 * `damaged(file, round)` is the text that caused it.
 */
class BrokenImportTest {
    private val phoneBackup = "vapo-backup-2030-01-20.json"
    private val files = listOf(phoneBackup, "vapo-desktop-backup-2030-01-20.json", "shared.vapo.json", "shared-qr-code.txt")
        .associateWith { checkNotNull(javaClass.getResource("/formats/1.0.0/$it")).readText() } + ("repeats" to repeats())

    /** 1,000 steps when unrolled, so one larger number makes more of them than a workflow may have. */
    private fun repeats() = WorkflowExchange.toFile(
        listOf(Workflow(id = "w-repeats", name = "Repeats", steps = listOf(WorkflowStep.Wait(1)) + List(3) { WorkflowStep.Repeat(steps = it + 1, times = 9) })),
    )

    private val limits = SafetySettings(
        maxTargetOn = true, maxTargetC = mapOf(Release100.VOLCANO to 175.0, Release100.VENTY to 175.0),
        heatWarnOn = true, heatWarnMin = 15, heatOffAfterWarn = true, heatOffGraceMin = 2,
    )

    /** The text of [file] after one to three kinds of damage. */
    private fun damaged(file: String, round: Int): String {
        val random = Random(round)
        var text = files.getValue(file)
        repeat(random.nextInt(1, 4)) {
            if (text.length < 2)
                return text
            val at = random.nextInt(text.length)
            val end = minOf(text.length, at + random.nextInt(1, 200))
            text = when (random.nextInt(16)) {
                0 -> text.take(at)
                1 -> text.removeRange(at, end)
                2 -> text.take(end) + text.substring(at)
                3 -> text.replaceRange(at, at + 1, random.nextInt(0x20, 0x2100).toChar().toString())
                4 -> text.replaceOne(NAME, random) { "\"new\":" }
                in 5..7 -> text.replaceOne(TEXT, random) { TEXTS.random(random) }
                else -> text.replaceOne(NUMBER, random) { NUMBERS.random(random) }
            }
        }
        return text
    }

    private fun String.replaceOne(token: Regex, random: Random, by: () -> String): String {
        val found = token.findAll(this).toList()
        return if (found.isEmpty()) this else replaceRange(checkNotNull(found.random(random).groups[1]).range, by())
    }

    @Suppress("TooGenericExceptionCaught") // whatever it is: the message has to name the round
    private fun check(file: String, rounds: IntRange, block: (ImportOffer) -> Unit) {
        for (round in rounds)
            try {
                block(readImport(TextInMemory(damaged(file, round))))
            } catch (e: Throwable) {
                throw AssertionError("damaged(\"$file\", $round): $e", e)
            }
    }

    @Test
    fun damagedFilesAreReadOrRefusedWithAReason() {
        var read = 0
        var refused = 0
        for (file in files.keys)
            check(file, 1..ROUNDS) { offer ->
                when (offer) {
                    is ImportOffer.Restore -> {
                        read++
                        offer.backup.workflows.forEach(::assertHarmless)
                    }
                    is ImportOffer.Workflows -> {
                        read++
                        assertTrue(offer.workflows.isNotEmpty())
                        offer.workflows.forEach { assertTrue(it.steps.isNotEmpty() && !it.hasTooManySteps) }
                        offer.workflows.forEach(::assertHarmless)
                    }
                    is ImportOffer.Refused -> {
                        refused++
                        // Never as "cannot be read right now", which stands for an unexpected error
                        assertTrue(offer.message in REASONS || offer.message is AppMessage.ImportTooLong, "${offer.message}")
                    }
                }
            }
        assertTrue(read > ROUNDS && refused > ROUNDS / 2, "the damage is of both kinds: $read read, $refused refused")
    }

    /** The whole way: replacing the data by a damaged backup, and the start of the app after that. */
    @Test
    fun aDamagedBackupChangesNoSafetyLimitAndTheAppStartsAgain() {
        var restored = 0
        check(phoneBackup, 1..RESTORES) { offer ->
            if (offer is ImportOffer.Restore)
            {
                restore(offer.backup)
                restored++
            }
        }
        assertTrue(restored > RESTORES / 10, "only $restored backups were readable enough to be restored")
    }

    private fun restore(backup: Backup) = runTest {
        val done = CompletableDeferred<Unit>()
        // An error in the background is what would end the app
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob() + CoroutineExceptionHandler { _, e -> done.completeExceptionally(e) })
        val store = InMemoryTextStore()
        val device = TestDevice(store, scope).start()
        device.settings.updateUncounted { it.copy(safety = limits) }
        device.work.replace(backup)
        scope.launch {
            device.work.state.first { it !is BackupWorkState.Running }
            device.work.restoring.first { !it }
            done.complete(Unit)
        }
        done.await()
        assertEquals(limits, device.settings.settings.value.safety)

        val restarted = TestDevice(InMemoryTextStore(store.files.toMap()), scope).start()
        testScheduler.advanceUntilIdle()
        assertTrue(restarted.problems.complete)
        assertEquals(limits, restarted.settings.settings.value.safety)
        assertEquals(device.workflows.workflows.value.map(::readable), restarted.workflows.workflows.value.map(::readable))
        assertEquals(device.sessions.summaries.value.map { it.id }, restarted.sessions.summaries.value.map { it.id })
        scope.cancel()
    }

    /** Without the text of the steps nobody can read: a number in it may be written in another way ("1e300" as "1.0E300"). */
    private fun readable(workflow: Workflow) = workflow.copy(steps = workflow.steps.filter { it !is WorkflowStep.Unknown })

    /** Merging takes over workflows, sessions and balloons only. */
    @Test
    fun aDamagedBackupMergedLeavesTheSettingsAlone() {
        val own = Release100.settings.copy(safety = limits)
        var merged = 0
        check(phoneBackup, 1..ROUNDS) { offer ->
            if (offer is ImportOffer.Restore)
            {
                assertEquals(own, offer.backup.balloonsMergedInto(own).copy(balloons = own.balloons, deletedBalloons = own.deletedBalloons))
                assertEquals(limits, offer.backup.restoredOver(own).safety)
                merged++
            }
        }
        assertTrue(merged > ROUNDS / 10, "only $merged backups were readable enough to be merged")
    }

    /** What the app does with each workflow: it can be shown, and no target in it gets past the limit of the user on its way to the device. */
    private fun assertHarmless(workflow: Workflow) {
        assertTrue(workflow.executionPlan().size <= MAX_PLAN_STEPS)
        workflow.steps.forEach { it.describe(En) }
        val targets = workflow.steps.flatMap { step -> step.duringTargets.map { it.celsius } + listOfNotNull((step as? WorkflowStep.SetTarget)?.celsius) }
        for (target in targets.filter(checked::add))
            assertTrue(sentToVolcano(target) in VOLCANO_ALLOWED && sentToVenty(target) in VENTY_ALLOWED, "target $target")
    }

    /** Targets that were sent already. */
    private val checked = mutableSetOf<Double>()

    private val volcanoWrites = FakeBleConnection()
    private val ventyWrites = FakeBleConnection()
    private val noScope = CoroutineScope(SupervisorJob())
    private val volcano = VolcanoDevice(Release100.VOLCANO, "Volcano", volcanoWrites, noScope) { limits.maxTargetC.getValue(Release100.VOLCANO) }
    private val venty = VentyDevice(Release100.VENTY, "Venty", ventyWrites, noScope) { limits.maxTargetC.getValue(Release100.VENTY) }

    private fun sentToVolcano(target: Double): Double {
        runTest { volcano.setTargetTemp(target) }
        return assertNotNull(VolcanoProtocol.decodeTemp(volcanoWrites.writes.removeLast().second))
    }

    private fun sentToVenty(target: Double): Double {
        runTest { venty.setTargetTemp(target) }
        val frame = ventyWrites.writes.removeLast().second
        return assertNotNull(VentyProtocol.parseStatus(frame)).targetTemp
    }

    private companion object {
        const val ROUNDS = 600
        const val RESTORES = 300

        val VOLCANO_ALLOWED = 40.0..175.0
        val VENTY_ALLOWED = 40.0..175.0

        val NUMBER = Regex("""[:,\[]\s*(-?\d+(?:\.\d+)?)""")
        val TEXT = Regex(""":\s*("[^"]*")""")
        val NAME = Regex("""("[^"]*":)""")

        val NUMBERS = listOf(
            "-1", "0", "1", "99999", "2147483647", "-2147483648", "2147483648", "9223372036854775807", "-9223372036854775808",
            "99999999999999999999", "0.05", "1e300", "-1e300", "1e999", "NaN", "null", "true", "\"190\"", "[]", "{}",
        )
        val TEXTS = listOf(
            "\"\"", "\"Balloon\"", "\"Venty\"", "\"wait\"", "\"repeat\"", "\"vapo-workflows\"", "\"\\u0000\\ud800\"", "\"${"x".repeat(5_000)}\"", "null", "7", "[]", "{}",
        )

        val REASONS = listOf(
            AppMessage.BackupTooNew, AppMessage.WorkflowsTooNew, AppMessage.FileNewerOrDamaged, AppMessage.ImportNothing,
        )
    }
}
