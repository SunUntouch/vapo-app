package sunny.app.sb.vapo.app

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.testing.SyncedPair
import sunny.app.sb.vapo.testing.SyncedPair.Companion.MINUTE
import sunny.app.sb.vapo.testing.SyncedPair.Companion.clockErrors
import sunny.app.sb.vapo.testing.SyncedPair.Companion.sessionOf
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The sync between phone and PC never loses a change, whatever the clocks of the two devices say (inbox/vapo-app#141). The rules
 * without wrong clocks are in BackupSyncTest and HistorySyncTest.
 */
class SyncConflictTest {

    /** Runs [test] for every wrong clock of the phone. */
    private fun withEveryClock(test: suspend TestScope.(SyncedPair, error: Long) -> Unit) = runTest {
        for (error in clockErrors)
        {
            val pair = SyncedPair(backgroundScope)
            pair.phone.clockError = error
            pair.start()
            test(pair, error)
        }
    }

    private fun assertAlike(pair: SyncedPair, error: Long) = assertEquals(pair.phone.content, pair.pc.content, "clock error $error")

    // ---------------------------------------------------------------- one after the other

    @Test
    fun theLaterEditWinsWithoutACopyInBothDirections() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for ((first, second) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            first.edit("w", "First")
            pair.settle()
            second.edit("w", "Second")
            pair.settle()
            for (device in pair.both)
                assertEquals(listOf("Second"), device.names, "clock error $error")
        }
    }

    @Test
    fun theLaterNoteWinsInBothDirections() = withEveryClock { pair, error ->
        pair.withSession()
        for ((first, second) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            first.sessions.annotate("s", "first", 5)
            pair.settle()
            second.sessions.annotate("s", "second", 2)
            pair.now += 1_000
            pair.settle()
            for (device in pair.both)
                assertEquals("second" to 2, device.session("s").let { it.note to it.rating }, "clock error $error")
        }
    }

    @Test
    fun deletingRightAfterAnEditOrTheEndOfTheSessionCounts() = withEveryClock { pair, error ->
        pair.withWorkflow().withSession()
        pair.phone.edit("w", "New")
        pair.settle()
        pair.pc.workflows.delete("w")
        pair.pc.sessions.delete("s")
        pair.settle()
        for (device in pair.both)
        {
            assertEquals(emptyList(), device.names, "clock error $error")
            assertEquals(emptySet(), device.sessionIds, "clock error $error")
        }
    }

    @Test
    fun whatIsBroughtBackStays() = withEveryClock { pair, error ->
        pair.withWorkflow().withSession()
        val old = pair.pc.backup()
        // The marker comes from the phone, bringing back happens on the PC
        pair.phone.workflows.delete("w")
        pair.phone.sessions.delete("s")
        pair.settle()
        assertEquals(emptySet(), pair.pc.sessionIds)
        old.mergeInto(pair.pc.settings, pair.pc.workflows, pair.pc.sessions)
        pair.settle()
        for (device in pair.both)
        {
            assertEquals(listOf("Old"), device.names, "clock error $error")
            assertEquals(setOf("s"), device.sessionIds, "clock error $error")
        }
        // The same with undo
        val removed = assertNotNull(pair.phone.workflows.delete("w"))
        pair.phone.write()
        pair.pc.round()
        pair.phone.workflows.restore(removed)
        pair.settle()
        assertEquals(listOf("Old"), pair.pc.names, "clock error $error")
    }

    /** The times of the markers do not tell when the other device switched on, because its clock differs. */
    @Test
    fun deletionsFromBeforeSwitchingOnNeverTravel() = runTest {
        for (error in clockErrors)
            for (phoneFirst in listOf(true, false))
            {
                val pair = SyncedPair(backgroundScope)
                pair.phone.clockError = error
                val (first, second) = if (phoneFirst) pair.phone to pair.pc else pair.pc to pair.phone
                pair.both.forEach { it.load() }
                for (device in pair.both)
                {
                    device.workflows.replaceAll(listOf(Workflow(id = "w", name = "Shared"), Workflow(id = "v", name = "Kept")))
                    device.sessions.save(sessionOf("s", 1_000_000, 60))
                }
                first.switchOn()
                pair.now += 1_000
                first.workflows.delete("w")
                first.sessions.delete("s")
                first.write()
                pair.now += 1_000
                second.switchOn()
                repeat(2) { pair.settle() }
                assertEquals(listOf("Kept", "Shared"), second.names, "clock error $error")
                assertEquals(setOf("s"), second.sessionIds, "clock error $error")
                assertEquals(listOf("Kept"), first.names, "what was tidied up stays gone there")
                // From now on they do
                first.workflows.delete("v")
                pair.settle()
                assertEquals(listOf("Shared"), second.names, "clock error $error")
            }
    }

    // ---------------------------------------------------------------- at the same time

    @Test
    fun ofTwoEditsBothStayAndOneIsACopy() = withEveryClock { pair, error ->
        pair.withWorkflow()
        pair.phone.edit("w", "From phone")
        pair.pc.edit("w", "From PC")
        pair.settle()
        assertAlike(pair, error)
        val names = pair.pc.names
        // The right clock or the one ahead wins; with a correct clock that is the later edit
        val phoneWins = error > 0
        assertEquals(if (phoneWins) listOf("From PC (PC)", "From phone") else listOf("From PC", "From phone (phone)"), names, "clock error $error")
        // The one that won keeps the id, and the next edit is an ordinary one
        pair.pc.edit("w", "Next")
        pair.settle()
        assertAlike(pair, error)
        assertEquals(2, pair.phone.names.size)
        assertEquals("Next", pair.phone.workflow("w").name)
    }

    @Test
    fun aDeletedCopyDoesNotComeBack() = withEveryClock { pair, error ->
        pair.withWorkflow()
        pair.phone.edit("w", "From phone")
        pair.pc.edit("w", "From PC")
        pair.settle()
        pair.phone.workflows.delete(pair.phone.workflows.workflows.value.first { it.id != "w" }.id)
        pair.settle()
        assertAlike(pair, error)
        assertEquals(1, pair.pc.names.size, "clock error $error")
    }

    @Test
    fun aStarHereAndAnEditThereBothCount() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for ((starring, editing) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            val on = !starring.workflow("w").favorite
            val name = "By ${editing.source}"
            starring.workflows.setFavorite("w", on)
            editing.edit("w", name)
            starring.workflows.setFavorite("w", !on)
            starring.workflows.setFavorite("w", on)
            pair.settle()
            assertAlike(pair, error)
            assertEquals(listOf(name), starring.names, "clock error $error")
        }
    }

    /** The edit is later, but it says nothing about star and lock, which it only carries along. */
    @Test
    fun aStarAndALockSurviveALaterEditOnTheOtherDevice() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for ((marking, editing) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
            for (on in listOf(true, false))
            {
                val lock = if (on) WorkflowLock.Delete else WorkflowLock.None
                val name = "$on by ${editing.source}"
                marking.workflows.setFavorite("w", on)
                marking.workflows.setLock("w", lock)
                pair.now += 1_000
                editing.edit("w", name)
                pair.settle()
                assertAlike(pair, error)
                assertEquals(listOf(name), marking.names, "clock error $error")
                assertEquals(on to lock, editing.workflow("w").let { it.favorite to it.lock }, "clock error $error, by ${marking.source}")
            }
    }

    @Test
    fun aStarHereAndALockThereBothCount() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for ((starring, locking) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            val on = !starring.workflow("w").favorite
            val lock = if (on) WorkflowLock.Full else WorkflowLock.None
            starring.workflows.setFavorite("w", on)
            pair.now += 1_000
            locking.workflows.setLock("w", lock)
            pair.settle()
            assertAlike(pair, error)
            assertEquals(on to lock, starring.workflow("w").let { it.favorite to it.lock }, "clock error $error")
        }
    }

    /** The lock was set to prevent just that; the other device did not know it yet. */
    @Test
    fun aWorkflowLockedHereAndDeletedThereComesBack() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for ((locking, deleting) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            locking.workflows.setLock("w", WorkflowLock.Delete)
            pair.now += 1_000
            deleting.workflows.delete("w")
            pair.settle()
            assertAlike(pair, error)
            assertEquals(WorkflowLock.Delete, deleting.workflow("w").lock, "clock error $error")
            // Unlocked and deleted on purpose it stays gone, although the file of the other device still has it locked
            deleting.workflows.setLock("w", WorkflowLock.None)
            assertNotNull(deleting.workflows.delete("w"))
            pair.settle()
            assertNull(deleting.workflows.get("w"), "clock error $error")
            pair.withWorkflow()
            locking.workflows.setLock("w", WorkflowLock.None)
            pair.settle()
        }
    }

    /**
     * The device that deletes knew the lock of the other one, so that must not bring the workflow back (inbox/vapo-app#152). Where it
     * is still locked it stays, as always.
     */
    @Test
    fun aLockThatLostDoesNotBringTheDeletedWorkflowBack() = withEveryClock { pair, error ->
        for ((there, deleting) in listOf(pair.pc to pair.phone, pair.phone to pair.pc))
            for (lost in listOf(WorkflowLock.None, WorkflowLock.Delete))
            {
                val id = "w$lost${there.source}"
                val case = "clock error $error, ${deleting.source} deletes, the lock there $lost"
                there.workflows.save(Workflow(id = id, name = "Old", lock = if (lost == WorkflowLock.None) WorkflowLock.Delete else WorkflowLock.None))
                pair.now += 1_000
                pair.settle()
                there.workflows.setLock(id, lost)
                pair.now += 1_000
                deleting.workflows.setLock(id, WorkflowLock.Full)
                there.write()
                deleting.round()
                deleting.workflows.setLock(id, WorkflowLock.None)
                assertNotNull(deleting.workflows.delete(id), case)
                pair.settle()
                assertNull(deleting.workflows.get(id), case)
                assertEquals(lost == WorkflowLock.None, there.workflows.get(id) == null, case)
            }
    }

    /** Content and lock changed at once have the same time: noted as a lost lock, the content would count as merged and get no copy. */
    @Test
    fun aLostLockDoesNotHideAContentThatLost() = withEveryClock { pair, error ->
        pair.withWorkflow()
        for (device in pair.both.reversed())
        {
            device.workflows.save(device.workflow("w").copy(name = "${device.source}", lock = WorkflowLock.Full))
            pair.now += 1_000
        }
        pair.settle()
        assertAlike(pair, error)
        // Which one is the copy depends on the clocks
        assertEquals(listOf("Desktop", "Phone"), pair.pc.names.map { it.substringBefore(" (") }, "clock error $error")
    }

    /** Like star and edit: a note only carries the rating along, and a rating the note. */
    @Test
    fun aRatingHereAndANoteThereBothCount() = withEveryClock { pair, error ->
        pair.withSession()
        pair.phone.sessions.annotate("s", "old note", 3)
        pair.settle()
        for ((rating, writing) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
            for (stars in listOf(5, 0, 2))
                for (ratingFirst in listOf(true, false))
                {
                    val note = "$stars $ratingFirst by ${writing.source}"
                    val rate = { rating.sessions.annotate("s", rating.session("s").note, stars) }
                    val write = { writing.sessions.annotate("s", note, writing.session("s").rating) }
                    for (change in if (ratingFirst) listOf(rate, write) else listOf(write, rate))
                    {
                        change()
                        pair.now += 1_000
                    }
                    pair.settle()
                    assertAlike(pair, error)
                    assertEquals(note to stars, rating.session("s").let { it.note to it.rating }, "clock error $error")
                }
        // A rating taken back before the other device has seen it does not make the deleted session return
        pair.phone.sessions.annotate("s", "n", 4)
        pair.settle()
        pair.phone.sessions.annotate("s", "n", 5)
        pair.settle()
        pair.pc.sessions.annotate("s", "n", 1)
        pair.pc.sessions.delete("s")
        pair.settle()
        assertEquals(emptySet(), pair.phone.sessionIds, "clock error $error")
    }

    @Test
    fun ofTwoNotesBothTextsStay() = withEveryClock { pair, error ->
        pair.withSession()
        pair.phone.sessions.annotate("s", "fruity\nmild", 4)
        pair.now += 1_000
        pair.pc.sessions.annotate("s", "mild\nnew grinder", 0)
        pair.settle()
        assertAlike(pair, error)
        val result = pair.pc.session("s")
        assertEquals(setOf("fruity", "mild", "new grinder"), result.note.lines().toSet(), "clock error $error")
        assertEquals(3, result.note.lines().size, "no line twice")
        assertEquals(4, result.rating)
        // Tidied up afterwards on one device, it stays tidy
        pair.phone.sessions.annotate("s", "tidy", 3)
        pair.settle()
        assertEquals("tidy", pair.pc.session("s").note, "clock error $error")
    }

    @Test
    fun whatWasChangedHereAndDeletedThereStays() = withEveryClock { pair, error ->
        pair.withWorkflow().withSession()
        for ((changing, deleting) in listOf(pair.phone to pair.pc, pair.pc to pair.phone))
        {
            changing.edit("w", "Changed by ${changing.source}")
            changing.sessions.annotate("s", "note of ${changing.source}", 3)
            // Later, and without having seen the change
            deleting.workflows.delete("w")
            deleting.sessions.delete("s")
            pair.settle()
            assertAlike(pair, error)
            assertEquals(listOf("Changed by ${changing.source}"), deleting.names, "clock error $error")
            assertEquals("note of ${changing.source}", deleting.session("s").note, "clock error $error")
            assertNotNull(deleting.sessions.get("s"), "with its curve")
        }
    }

    @Test
    fun theRestOfASessionDeletedElsewhereHalfwayStays() = withEveryClock { pair, error ->
        val start = pair.phone.clock()
        pair.phone.runningId = "s"
        pair.phone.sessions.save(sessionOf("s", start, 60))
        pair.settle()
        pair.pc.sessions.delete("s")
        pair.now += 30_000
        pair.phone.sessions.save(sessionOf("s", start, 600))
        pair.phone.runningId = null
        pair.settle()
        for (device in pair.both)
            assertEquals(start + 600_000, device.session("s").endedAt, "clock error $error")
    }

    /**
     * Random changes on both devices with random syncs in between. What a device showed last and nobody changed or deleted there
     * afterwards must exist in the end, and both devices must be alike. A star or lock changed on one device only is the same on
     * both in the end, whatever else happened to the workflow.
     */
    @Test
    fun randomChangesLoseNothing() = runTest {
        for (seed in 0 until 300)
        {
            val random = Random(seed)
            val pair = SyncedPair(backgroundScope)
            for (device in pair.both)
                device.clockError = clockErrors.random(random)
            pair.start()
            val wanted = mutableSetOf<String>()
            val marks = Marks()
            var made = 0
            repeat(25) { _ ->
                val device = pair.both.random(random)
                val target = device.workflows.workflows.value.randomOrNull(random)
                val content = "c${made++}"
                val shown = target?.steps?.firstOrNull()?.let { (it as WorkflowStep.Notify).text }
                when (random.nextInt(14)) {
                    0, 1 -> {
                        device.workflows.save(Workflow(id = content, name = "W", steps = listOf(WorkflowStep.Notify(content))))
                        wanted += content
                    }
                    2, 3, 4 -> if (target != null) {
                        device.workflows.save(target.copy(steps = listOf(WorkflowStep.Notify(content))))
                        wanted -= shown.orEmpty()
                        wanted += content
                    }
                    // The other device keeps one that is locked there, also when it was unlocked here (WorkflowRepository.syncIn)
                    5 -> if (target != null && target.id !in marks.locks && pair.both.none { it.workflows.get(target.id)?.canDelete == false }) {
                        device.workflows.delete(target.id)
                        wanted -= shown.orEmpty()
                        marks.forget(target.id)
                    }
                    6, 10 -> if (target != null) {
                        device.workflows.setFavorite(target.id, !target.favorite)
                        marks.stars.getOrPut(target.id, ::mutableMapOf)[device.source] = !target.favorite
                    }
                    11 -> if (target != null) {
                        val lock = if (target.canDelete) WorkflowLock.Delete else WorkflowLock.None
                        device.workflows.setLock(target.id, lock)
                        marks.locks.getOrPut(target.id, ::mutableMapOf)[device.source] = lock
                    }
                    12 -> {
                        pair.settle()
                        marks.check(pair, "seed $seed")
                    }
                    // The clock is set a little, forwards or back
                    7 -> device.clockError += random.nextLong(-3 * MINUTE, 3 * MINUTE)
                    else -> device.round()
                }
                pair.now += random.nextLong(1, 5 * MINUTE)
            }
            pair.settle()
            assertEquals(pair.phone.content, pair.pc.content, "seed $seed")
            marks.check(pair, "seed $seed")
            val there = pair.pc.workflows.workflows.value.map { (it.steps.first() as WorkflowStep.Notify).text }
            assertEquals(emptySet(), wanted - there.toSet(), "seed $seed")
            assertEquals(there.toSet().size, there.size, "seed $seed: no content twice")
        }
    }

    /** The stars and locks set since both devices were alike, per workflow and device. */
    private class Marks {
        val stars = mutableMapOf<String, MutableMap<BackupSource, Boolean>>()
        val locks = mutableMapOf<String, MutableMap<BackupSource, WorkflowLock>>()

        /** A deletion met by an edit brings back the version of the other device. */
        fun forget(id: String) {
            stars[id] = BackupSource.entries.associateWithTo(mutableMapOf()) { false }
            locks[id] = BackupSource.entries.associateWithTo(mutableMapOf()) { WorkflowLock.None }
        }

        /** Those set on one device only must be there now; of two different ones either may win. */
        fun check(pair: SyncedPair, message: String) {
            for (device in pair.both)
                for (workflow in device.workflows.workflows.value)
                {
                    stars[workflow.id]?.values?.singleOrNull()?.let { assertEquals(it, workflow.favorite, "$message: star") }
                    locks[workflow.id]?.values?.singleOrNull()?.let { assertEquals(it, workflow.lock, "$message: lock") }
                }
            stars.clear()
            locks.clear()
        }
    }

    // ---------------------------------------------------------------- with an app from before these rules

    @Test
    fun anOlderAppOnTheOtherSideLosesNothingEither() = runTest {
        for (error in clockErrors)
        {
            val pair = SyncedPair(backgroundScope)
            pair.phone.clockError = error
            pair.phone.isOldApp = true
            pair.start().withWorkflow().withSession()
            // One after the other nothing is copied
            pair.phone.edit("w", "By the old app")
            pair.settle()
            assertEquals(listOf("By the old app"), pair.pc.names, "clock error $error")
            pair.pc.edit("w", "By the new app")
            pair.settle()
            assertEquals(listOf("By the new app"), pair.phone.names, "clock error $error")
            pair.phone.workflows.delete("w")
            pair.settle()
            assertEquals(emptyList(), pair.pc.names, "clock error $error")
        }
    }

    /** The old app takes the PC's version and does not keep its own; the PC sees both and does it. */
    @Test
    fun thePcKeepsTheVersionTheOlderAppIsAboutToLose() = runTest {
        val pair = SyncedPair(backgroundScope)
        pair.phone.isOldApp = true
        pair.start().withWorkflow()
        pair.phone.edit("w", "From phone")
        pair.pc.edit("w", "From PC")
        pair.phone.write()
        repeat(3) { pair.pc.round() }
        assertEquals(listOf("From PC", "From phone (phone)"), pair.pc.names)
    }

    @Test
    fun filesWithoutTheNewFieldsReadAndTheOldAppIgnoresThem() = runTest {
        val old = """{"id":"w","name":"W","steps":[],"changedAt":7}"""
        val read = VapoJson.decodeFromString(Workflow.serializer(), old)
        assertEquals(listOf(7L, 7L, 7L), listOf(read.contentVersion, read.favoriteVersion, read.lockVersion))
        assertEquals(emptyList(), read.replaced)
        val pair = SyncedPair(backgroundScope).start().withWorkflow().withSession()
        pair.phone.edit("w", "New")
        pair.phone.sessions.annotate("s", "x", 1)
        val text = pair.phone.backup().encode()
        // The format stays the same, so an old app reads the file; it ignores fields it does not know
        assertTrue("\"version\":1," in text && "\"replaced\":[" in text)
        assertTrue(VapoJson.configuration.ignoreUnknownKeys)
    }

    // ---------------------------------------------------------------- what stays on its device

    @Test
    fun sessionsWithDemoDevicesStayOnTheirDevice() = runTest {
        val pair = SyncedPair(backgroundScope).start().withSession()
        val demo = sessionOf("demo", pair.phone.clock(), 60, address = DemoBlePlatform.VOLCANO_ADDRESS)
        pair.phone.sessions.save(demo)
        pair.settle()
        assertEquals(setOf("s"), pair.pc.sessionIds)
        assertEquals(setOf("s", "demo"), pair.phone.sessionIds, "it is not deleted here either")
        assertTrue(pair.phone.backup().sessions.any { it.id == "demo" }, "the backup holds everything")
        // One an older app brought over can be deleted from either side
        pair.pc.sessions.save(demo)
        pair.phone.sessions.delete("demo")
        pair.settle()
        assertEquals(setOf("s"), pair.pc.sessionIds)
    }

    @Test
    fun practiceItemsOfAnUnfinishedTourStayOnTheirDevice() = runTest {
        val pair = SyncedPair(backgroundScope).start().withWorkflow()
        val phone = pair.phone
        phone.workflows.save(Workflow(id = "practice", name = "Practice"))
        phone.settings.update {
            it.copy(
                balloons = listOf(sunny.app.sb.vapo.settings.BalloonProfile(id = "pb", name = "Practice")),
                tutorial = TutorialSettings(step = "Save", workflowId = "practice", balloonIds = listOf("pb")),
            )
        }
        assertTrue(phone.settings.settings.value.tutorial.unfinished)
        // For a step of another version there is no dialog to go on or end: it would stop the backup for good
        assertTrue(!TutorialSettings(step = "StepOfANewerApp").unfinished)
        pair.settle()
        assertEquals(listOf("Old"), pair.pc.names)
        assertEquals(emptyList(), pair.pc.settings.settings.value.balloons)
        // Kept at the end of the tour, they are ordinary ones
        phone.settings.update { it.copy(tutorial = TutorialSettings()) }
        pair.settle()
        assertEquals(listOf("Old", "Practice"), pair.pc.names)
        assertEquals(1, pair.pc.settings.settings.value.balloons.size)
    }

    /** The star of the example is newer, but it says nothing about the content: the edited version stays the workflow (see also HistorySyncTest). */
    @Test
    fun aStarOnAnUntouchedExampleDoesNotBeatAnEditedOne() = runTest {
        val example = DefaultWorkflows.all(sunny.app.sb.vapo.i18n.En).first()
        val pair = SyncedPair(backgroundScope)
        pair.both.forEach { it.start() }
        pair.phone.workflows.replaceAll(listOf(example.copy(name = "Mine")))
        pair.pc.workflows.replaceAll(listOf(example))
        pair.pc.workflows.setFavorite(example.id, true)
        pair.settle()
        for (device in pair.both)
        {
            assertEquals(listOf("Mine"), device.names)
            assertTrue(device.workflow(example.id).favorite)
        }
    }
}
