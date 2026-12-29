package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Choice of the dial's start button (#52), the launcher shortcut order (#53) and the short names. */
class QuickStartTest {

    private val bong = Workflow(id = "bong", name = "Volcano Bong")
    private val balloons = Workflow(id = "balloons", name = "Volcano 3 Ballons")
    private val instant = Workflow(id = "instant", name = "Volcano Bong Instant", favorite = true, runCount = 102, lastRunAt = 2_000)
    private val single = Workflow(id = "single", name = "Volcano Ballon 1", favorite = true, runCount = 16, lastRunAt = 1_000)

    @Test
    fun ringOffersTheLastUsedWorkflow() {
        assertEquals("instant", ringStartChoice(listOf(bong, balloons, instant, single))?.id)
        // The last used one wins over list order and favorites
        val recentBong = bong.copy(lastRunAt = 3_000)
        assertEquals("bong", ringStartChoice(listOf(recentBong, instant, single))?.id)
    }

    @Test
    fun ringFallsBackToFavoriteThenFirst() {
        val fresh = listOf(bong, balloons, instant.copy(lastRunAt = null), single.copy(lastRunAt = null))
        assertEquals("instant", ringStartChoice(fresh)?.id)
        assertEquals("bong", ringStartChoice(listOf(bong, balloons))?.id)
        assertNull(ringStartChoice(emptyList()))
    }

    @Test
    fun ringMenuListsTheOtherFavorites() {
        val all = listOf(bong, instant, balloons, single)
        assertEquals(listOf("single"), ringStartOthers(all, instant).map { it.id })
        // A chosen workflow that is no favorite: all favorites, in list order
        assertEquals(listOf("instant", "single"), ringStartOthers(all, bong).map { it.id })
    }

    @Test
    fun shortcutsPutFavoritesFirstThenRecent() {
        // The phone's list order from #53: the favorite stood third and was cut off
        val order = shortcutOrder(listOf(bong, balloons, instant, single.copy(favorite = false)))
        assertEquals(listOf("instant", "single", "bong", "balloons"), order.map { it.id })
        // Equal ones keep the list order
        assertEquals(listOf("bong", "balloons"), shortcutOrder(listOf(bong, balloons)).map { it.id })
    }

    @Test
    fun shortNameDropsTheRepeatedDevice() {
        assertEquals("Bong Instant", shortWorkflowName("Volcano Bong Instant", "Volcano Hybrid"))
        assertEquals("Bong Instant", shortWorkflowName("volcano Bong Instant", "Volcano Hybrid"))
        assertEquals("Morning", shortWorkflowName("Morning", "Venty"))
        // Nothing would be left, or the word only starts the same
        assertEquals("Volcano", shortWorkflowName("Volcano", "Volcano Hybrid"))
        assertEquals("Volcanos rock", shortWorkflowName("Volcanos rock", "Volcano Hybrid"))
    }
}
