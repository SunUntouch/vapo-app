package sunny.app.sb.vapo.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Deletion markers of the history sync (inbox/vapo-app#128). */
class TombstoneTest {

    @Test
    fun markingAgainReplacesTheOlderMarker() {
        val list = emptyList<Tombstone>().marked("a", 1).marked("b", 2).marked("a", 3)
        assertEquals(listOf(Tombstone("b", 2), Tombstone("a", 3)), list)
        assertEquals(listOf(Tombstone("a", 3)), list.unmarked(listOf("b", "unknown")))
    }

    @Test
    fun atMostFiveThousandStayAndTheOldestFallOut() {
        val full = (1..MAX_TOMBSTONES).map { Tombstone("id$it", it.toLong() + 100) }
        val more = full.marked("new", 1_000_000)
        assertEquals(MAX_TOMBSTONES, more.size)
        assertFalse(more.any { it.id == "id1" })
        assertEquals("new", more.last().id)
        // Even an old marker that comes in late is weighed by its time
        val late = full.marked("late", 0)
        assertEquals(full, late)
    }

    @Test
    fun mergingKeepsTheNewestMarkerPerId() {
        val here = listOf(Tombstone("a", 5), Tombstone("b", 1))
        val there = listOf(Tombstone("b", 7), Tombstone("c", 2))
        assertEquals(listOf(Tombstone("a", 5), Tombstone("b", 7), Tombstone("c", 2)), mergedTombstones(here, there))
        assertEquals(here, mergedTombstones(here, here))
    }

    @Test
    fun aMarkerDeletesOnlyWhenItIsNewer() {
        assertTrue(syncDeletes(markerAt = 10, liveAt = 9, deletedHere = false))
        assertFalse(syncDeletes(markerAt = 9, liveAt = 10, deletedHere = true))
        assertFalse(syncDeletes(markerAt = null, liveAt = 0, deletedHere = false))
        // A tie keeps the state of this device
        assertFalse(syncDeletes(markerAt = 10, liveAt = 10, deletedHere = false))
        assertTrue(syncDeletes(markerAt = 10, liveAt = 10, deletedHere = true))
    }
}
