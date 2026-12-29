package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionStats
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.storage.VapoJson

/** Maintenance: heating hours, days or sessions since a task was done, per device. */
class MaintenanceTest {

    private fun session(address: String, startedAt: Long, heatingSec: Int) =
        SessionSummary("s$startedAt", address, "Volcano", DeviceModel.VolcanoHybrid, startedAt, startedAt + 1, SessionStats(heatingSec, heatingSec, 0, 0))

    @Test
    fun countsOnlyThisDeviceAfterTheTaskWasDone() {
        val sessions = listOf(session("A", 100, 3_000), session("A", 300, 2_000), session("B", 400, 9_999), session("A", 50, 7_777))
        assertEquals(5_000, heatingSince(sessions, "A", since = 100))
        assertEquals(2_000, heatingSince(sessions, "A", since = 200))
    }

    @Test
    fun dueAfterTheInterval() {
        val task = MaintenanceTask("t", "Screens", every = 1, doneAt = 0)
        val sessions = listOf(session("A", 10, 3_000))
        val notYet = maintenanceOf(listOf(task), sessions, "A", now = 0).single()
        assertFalse(notYet.due)
        val due = maintenanceOf(listOf(task), sessions + session("A", 20, 700), "A", now = 0).single()
        assertTrue(due.due)
        assertEquals(3_700, due.used)
    }

    @Test
    fun sessionsCountOnlyThisDeviceSinceDone() {
        // Bong water every 3 sessions, changed at t = 100
        val task = MaintenanceTask("w", "Bong water", every = 3, doneAt = 100, unit = MaintenanceUnit.Sessions)
        val sessions = listOf(session("A", 50, 60), session("A", 150, 60), session("B", 160, 60), session("A", 200, 60))
        val two = maintenanceOf(listOf(task), sessions, "A", now = 0).single()
        assertEquals(2, two.used)
        assertFalse(two.due)
        assertEquals("2", two.usedText)
        val three = maintenanceOf(listOf(task), sessions + session("A", 300, 0), "A", now = 0).single()
        assertTrue(three.due)
    }

    @Test
    fun daysCountTheCalendarTime() {
        val doneAt = 1_000L
        val task = MaintenanceTask("w", "Bong water", every = 2, doneAt = doneAt, unit = MaintenanceUnit.Days)
        val oneAndAHalf = maintenanceOf(listOf(task), emptyList(), "A", now = doneAt + DAY_MS * 3 / 2).single()
        assertFalse(oneAndAHalf.due)
        assertEquals("1", oneAndAHalf.usedText)
        assertEquals(0.75f, oneAndAHalf.progress)
        val two = maintenanceOf(listOf(task), emptyList(), "A", now = doneAt + 2 * DAY_MS).single()
        assertTrue(two.due)
    }

    @Test
    fun daysFromTheStartBeginAtTheFirstSession() {
        // "Count the whole history" (doneAt = 0): the days start at the device's first session
        val task = MaintenanceTask("w", "Bong water", every = 5, doneAt = 0, unit = MaintenanceUnit.Days)
        val first = 10 * DAY_MS
        val sessions = listOf(session("A", first, 60), session("B", DAY_MS, 60))
        assertEquals(3 * DAY_MS, maintenanceOf(listOf(task), sessions, "A", now = first + 3 * DAY_MS).single().used)
        // Without a session nothing has passed yet
        assertEquals(0, maintenanceOf(listOf(task), emptyList(), "A", now = first).single().used)
    }

    @Test
    fun oldTasksStillLoadAsHeatingHours() {
        // Saved by v0.39–v0.42: no unit, the interval under its old name
        val old = VapoJson.decodeFromString(MaintenanceTask.serializer(), """{"id":"t","name":"Screens","everyHours":20,"doneAt":5}""")
        assertEquals(20, old.every)
        assertEquals(MaintenanceUnit.HeatingHours, old.unit)
        // And the new one survives a round trip
        val bong = MaintenanceTask("w", "Bong water", every = 3, unit = MaintenanceUnit.Sessions)
        assertEquals(bong, VapoJson.decodeFromString(MaintenanceTask.serializer(), VapoJson.encodeToString(MaintenanceTask.serializer(), bong)))
    }

    @Test
    fun suggestionsAddOnlyWhatIsMissing() {
        val existing = suggestedMaintenance(DeviceModel.VolcanoHybrid, De, now = 1).filterNot { it.unit == MaintenanceUnit.Sessions }
        val missing = missingSuggestions(existing, DeviceModel.VolcanoHybrid, De, now = 1)
        assertEquals(listOf(De.taskChangeFilterWater), missing.map { it.name })
        assertEquals(MaintenanceUnit.Sessions, missing.single().unit)
        // Added in German, then the app was switched to English: the same tasks under another name
        assertEquals(listOf(En.taskChangeFilterWater), missingSuggestions(existing, DeviceModel.VolcanoHybrid, En, now = 1).map { it.name })
        // Added before 1.0, when the suggestion had another name
        for (old in listOf("Bongwasser wechseln", "Change the bong water"))
            assertEquals(emptyList(), missingSuggestions(existing + missing.single().copy(name = old), DeviceModel.VolcanoHybrid, De, now = 1))
        // The Venty gets no water filter
        assertTrue(suggestedMaintenance(DeviceModel.Venty, De, now = 1).none { it.name == De.taskChangeFilterWater })
    }
}
