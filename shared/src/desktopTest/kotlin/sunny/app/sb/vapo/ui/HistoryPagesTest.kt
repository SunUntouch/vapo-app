package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.MAX_COMPARED
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.util.currentTimeMillis

/** The history pages keep the user's data and input (inbox/vapo-app#147). The texts are the English ones. */
@OptIn(ExperimentalTestApi::class)
class HistoryPagesTest {
    private val store = FaultyTextStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    /** How far the time of day of the repository differs from the real one. */
    private var wallError = 0L
    private val repo = SessionRepository(store, scope, clock = { currentTimeMillis() + wallError })
    private val now = currentTimeMillis()

    private var opts by mutableStateOf(HistorySettings())
    private val nav = HistoryNav()

    /** What `rememberSaveable` works with; replaced by [recreate]. */
    private var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })

    @AfterTest
    fun stop() = scope.cancel()

    private fun stored(count: Int) = runBlocking {
        repo.load()
        repeat(count) {
            val start = now - (count - it) * 60_000L
            repo.save(Session("s$it", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 50_000, List(26) { i -> Sample(i * 2, 150.0 + i, 180.0) }))
        }
    }

    private fun onPage(size: Size = Size(420f, 900f), test: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size, Density(1f)) {
            setContent {
                registry?.let { CompositionLocalProvider(LocalSaveableStateRegistry provides it) { VapoTheme { Tab() } } }
            }
            waitForIdle()
            test()
        }

    @Composable
    private fun Tab() = HistoryTab(nav, null, repo, BleLog(), opts, { opts = it(opts) }, { _, _ -> })

    /** Like turning the phone: the page is built anew from what `rememberSaveable` kept. */
    private fun SkikoComposeUiTest.recreate() {
        val saved = checkNotNull(registry).performSave()
        registry = null
        waitForIdle()
        registry = SaveableStateRegistry(saved) { true }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.shows(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.tap(text: String) {
        onNodeWithText(text).performClick()
        waitForIdle()
    }

    private fun SkikoComposeUiTest.tapIcon(description: String) {
        onNode(hasContentDescription(description)).performClick()
        waitForIdle()
    }

    private val ids get() = repo.summaries.value.map { it.id }

    /** An arrow key is one step of the slider: 1 % of its range was rounded back to where it was (inbox/vapo-app#146). */
    @Test
    fun theCurveLimitMovesWithTheArrowKeys() {
        stored(2)
        onPage {
            tapIcon("Customize history")
            val before = opts.keepCurves
            val slider = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            slider.performScrollTo().requestFocus()
            slider.performKeyInput { pressKey(Key.DirectionLeft) }
            waitForIdle()
            assertEquals(before - 20, opts.keepCurves)
            slider.performKeyInput { pressKey(Key.DirectionRight) }
            waitForIdle()
            assertEquals(before, opts.keepCurves)
        }
    }

    /** Moving the slider alone deletes nothing; letting go asks first, with the number of curves. */
    @Test
    fun theCurveLimitAsksBeforeItDeletes() {
        stored(60)
        onPage {
            tapIcon("Customize history")
            val slider = onNode(SemanticsMatcher("curve limit slider") {
                val range: ProgressBarRangeInfo? = it.config.getOrElseNullable(SemanticsProperties.ProgressBarRangeInfo) { null }
                SemanticsActions.SetProgress in it.config && range?.range?.endInclusive == SessionRepository.MAX_KEEP_CURVES.toFloat()
            })
            slider.performScrollTo()
            val before = opts
            slider.performTouchInput {
                down(Offset(width * 0.2f, height / 2f))
                moveTo(Offset(width * 0.1f, height / 2f))
                moveTo(Offset(-100f, height / 2f))
            }
            waitForIdle()
            assertEquals(before, opts, "still under the finger")
            slider.performTouchInput { up() }
            waitForIdle()
            assertEquals(before, opts, "not confirmed")
            assertTrue(shows("40 older curves"))
            recreate()
            assertTrue(shows("40 older curves"), "the question survives a rotated screen")
            tap("Cancel")
            assertEquals(before, opts)
            slider.performTouchInput { down(Offset(width * 0.2f, height / 2f)); moveTo(Offset(-100f, height / 2f)); up() }
            waitForIdle()
            tap("Delete")
            assertEquals(SessionRepository.MIN_KEEP_CURVES, opts.keepCurves)
            // Raising it deletes nothing and needs no question
            slider.performTouchInput { down(Offset(width * 0.1f, height / 2f)); moveTo(Offset(width + 100f, height / 2f)); up() }
            waitForIdle()
            assertEquals(SessionRepository.MAX_KEEP_CURVES, opts.keepCurves)
        }
    }

    @Test
    fun aDeletedSessionComesBackWithUndo() {
        stored(2)
        onPage {
            fun delete(id: String) {
                nav.sessionId = id
                waitForIdle()
                onNodeWithText("Delete").performScrollTo()
                tap("Delete")
            }
            delete("s0")
            assertEquals(listOf("s1"), ids)
            delete("s1")
            assertEquals(emptyList(), ids)
            recreate()
            // One message after the other, each for its own session, the one deleted last first
            tap("Undo")
            assertEquals(listOf("s1"), ids)
            tap("Undo")
            assertEquals(listOf("s1", "s0"), ids)
            assertEquals(26, runBlocking { repo.get("s1") }?.samples?.size)
        }
    }

    /** The clock of the phone was wrong when the session was deleted and is set while the message is shown (inbox/vapo-app#142). */
    @Test
    fun theUndoStaysWhenTheTimeOfDayJumps() {
        // The first one ended before the wrong time: a deletion never counts as earlier than the end of its session
        stored(20)
        wallError = -10 * 60_000
        runBlocking { repo.deleteUndoable("s0") }
        wallError = 0
        onPage {
            tap("Undo")
            assertEquals(20, ids.size)
        }
    }

    @Test
    fun withoutItsCurveASessionIsOnlyDeletedAfterAQuestion() {
        stored(2)
        nav.sessionId = "s0"
        store.failingReads = FaultyTextStore.ALWAYS
        onPage {
            assertTrue(shows("The curve of this session could not be read"))
            tap("Delete")
            assertEquals(2, ids.size)
            assertTrue(shows("Delete for good?"))
            tap("Delete")
            assertEquals(listOf("s1"), ids)
        }
    }

    @Test
    fun pagesOverSeveralSessionsSayWhatTheyCouldNotRead() {
        stored(3)
        store.failingReads = FaultyTextStore.ALWAYS
        nav.compareIds = listOf("s0", "s1")
        onPage {
            assertTrue(shows("2 sessions could not be read"))
            nav.compareIds = null
            nav.section = HistorySection.Protocol
            waitForIdle()
            assertTrue(shows("3 sessions could not be read"))
            store.failingReads = 0
            tap("Try again")
            assertTrue(!shows("could not be read"))
        }
    }

    @Test
    fun aHalfWrittenNoteSurvivesARotatedScreen() {
        stored(1)
        nav.sessionId = "s0"
        onPage {
            tap("Add note")
            onNode(hasSetTextAction()).performTextInput("fruity")
            recreate()
            onNode(hasSetTextAction() and hasText("fruity")).assertIsDisplayed()
        }
    }

    /** Another device's note comes in by the history sync while the dialog is open (inbox/vapo-app#141). */
    @Test
    fun aNoteThatArrivesWhileWritingStaysBesideTheTypedOne() {
        stored(1)
        repo.annotate("s0", "old", 0)
        nav.sessionId = "s0"
        fun arrives(note: String) = runBlocking {
            val here = repo.summaries.value.single()
            repo.syncIn(listOf(here.copy(note = note, rating = 3).changedFrom(here, here.changedAt + 60_000)), emptyList(), emptyList())
        }
        onPage {
            tap("Edit note")
            onNode(hasSetTextAction()).performTextInput("typed ")
            arrives("old\nfrom the phone")
            recreate()
            tap("Save")
            assertEquals("typed old\nfrom the phone", repo.summaries.value.single().note)
            assertEquals(3, repo.summaries.value.single().rating)
            // Nothing typed: the new one just stays
            tap("Edit note")
            arrives("tidied up")
            waitForIdle()
            tap("Save")
            assertEquals("tidied up", repo.summaries.value.single().note)
            // A line taken out here does not come back with a line that arrives
            tap("Edit note")
            onNode(hasSetTextAction()).performTextReplacement("typed")
            arrives("tidied up\nand more")
            waitForIdle()
            tap("Save")
            assertEquals("typed\nand more", repo.summaries.value.single().note)
        }
    }

    /** Deleted on the other device while the note is being typed (inbox/vapo-app#152). */
    @Test
    fun aSessionDeletedElsewhereWhileWritingKeepsTheNote() {
        stored(1)
        nav.sessionId = "s0"
        fun deletedThere() = runBlocking {
            val here = repo.summaries.value.single()
            repo.syncIn(emptyList(), emptyList(), listOf(Tombstone("s0", maxOf(here.changedAt, here.endedAt) + 60_000, here.versions, here.endedAt)))
        }
        onPage {
            tap("Add note")
            onNode(hasSetTextAction()).performTextInput("fruity")
            deletedThere()
            waitForIdle()
            tap("Save")
            assertEquals("fruity", repo.summaries.value.single().note)
            // Closed without a change: the deletion counts
            tap("Edit note")
            tap("Cancel")
            deletedThere()
            waitForIdle()
            assertEquals(emptyList(), ids)
        }
    }

    /** The page shows what the curve covers when a sync brought only its first part, and the figures of the whole session. */
    @Test
    fun aCurveOfTheFirstPartSaysSo() {
        stored(1)
        nav.sessionId = "s0"
        val whole = repo.summaries.value.single()
        val first = runBlocking { checkNotNull(repo.get("s0")) }
        onPage {
            assertTrue(!shows("covers only"))
            val later = whole.copy(endedAt = whole.endedAt + 600_000, stats = whole.stats.copy(durationSec = 650, hits = 77))
            runBlocking { repo.delete("s0", mark = false); repo.syncIn(listOf(later), listOf(first), emptyList()) }
            waitForIdle()
            assertTrue(shows("covers only the first 0:50"))
            assertTrue(shows("77"))
            // So does the comparison
            nav.sessionId = null
            nav.compareIds = listOf("s0")
            waitForIdle()
            assertTrue(shows("covers only the first 0:50"))
            nav.compareIds = null
            nav.sessionId = "s0"
            waitForIdle()
            runBlocking { repo.syncIn(listOf(later), listOf(first.copy(endedAt = later.endedAt)), emptyList()) }
            waitForIdle()
            assertTrue(!shows("covers only"))
        }
    }

    // --- Switched off (inbox/vapo-app#132) ---

    @Test
    fun withoutRunLogTheEmptyLogLeadsToItsSwitch() {
        stored(1)
        nav.section = HistorySection.Protocol
        onPage {
            assertTrue(shows("The run log is switched off"))
            tap("Customize history")
            tap("Record a run log")
            assertTrue(opts.runLog)
            assertTrue(!shows("The run log is switched off"))
        }
    }

    @Test
    fun aSessionWithoutRunLogSaysWhy() {
        stored(1)
        nav.sessionId = "s0"
        onPage {
            tap("Run log (0 entries)")
            assertTrue(shows("The run log is switched off"))
            opts = opts.copy(runLog = true)
            waitForIdle()
            assertTrue(shows("switched off during this session"))
        }
    }

    @Test
    fun withoutCountingTheUsagePageSaysSo() = runSkikoComposeUiTest(Size(420f, 900f), Density(1f)) {
        var counting by mutableStateOf(false)
        setContent { VapoTheme { UsageScreen(UsageTracker(store, scope), {}, counting, { counting = it }) } }
        assertTrue(shows(En.usageOff))
        onNodeWithText(En.usageSetting, substring = true).performClick()
        waitForIdle()
        assertTrue(shows(En.usageEmpty) && !shows(En.usageOff))
    }

    @Test
    fun aComparisonTakesOnlyAsManySessionsAsItCanShow() {
        stored(MAX_COMPARED + 5)
        onPage {
            tapIcon("Compare sessions")
            tap("Select all")
            assertTrue(shows("At most $MAX_COMPARED sessions"))
            tap("Compare ($MAX_COMPARED)")
            assertEquals(MAX_COMPARED, nav.compareIds?.size)
            assertEquals("s${MAX_COMPARED + 4}", nav.compareIds?.first(), "the newest ones")
        }
    }

    /** The chart fills most of a phone in landscape: an upward swipe on it must scroll the page. */
    @Test
    fun swipingUpOnTheComparisonChartScrollsThePage() {
        stored(3)
        nav.compareIds = listOf("s0", "s1", "s2")
        onPage(Size(420f, 420f)) {
            val page = onNode(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            fun scrolled() = page.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            page.performTouchInput { swipe(Offset(200f, 250f), Offset(205f, 100f), 200) }
            waitForIdle()
            assertTrue(scrolled() > 50f, "scrolled by ${scrolled()}")
        }
    }
}
