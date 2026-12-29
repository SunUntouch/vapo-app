package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.epochOfDate

/** The protocol over all sessions (order, filters, days) and the temperature span of a session. */
class ProtocolDataTest {

    private val monday = epochOfDate(2026, 11, 9) + 20 * 3_600_000L
    private val tuesday = epochOfDate(2026, 11, 10) + 20 * 3_600_000L

    private fun session(id: String, start: Long, label: String, vararg events: Pair<Long, EventKind>) = Session(
        id, "addr", label, DeviceModel.VolcanoHybrid, start, start + 60_000L,
        events = events.map { (t, kind) -> SessionEvent(t, kind) },
    )

    private val sessions = listOf(
        session("a", monday, "Volcano", 0L to EventKind.Connected, 1_000L to EventKind.BleWrite, 2_000L to EventKind.Disconnected),
        session("b", tuesday, "Venty", 0L to EventKind.Connected, 500L to EventKind.ManualHeater),
    )

    @Test
    fun newestFirstWithoutTechnicalEntries() {
        val lines = protocolLines(sessions)
        assertEquals(
            listOf(EventKind.ManualHeater, EventKind.Connected, EventKind.Disconnected, EventKind.Connected),
            lines.map { it.event.kind },
        )
        assertEquals(tuesday + 500, lines.first().atMs)
        // Two days, the newer one first
        assertEquals(listOf(DayKey(2026, 11, 10), DayKey(2026, 11, 9)), lines.byDay().map { it.first })
    }

    @Test
    fun filtersByDeviceProblemsAndTechnicalEntries() {
        assertEquals(setOf("Volcano"), protocolLines(sessions, ProtocolFilter(hiddenDevices = setOf("Venty"))).map { it.session.label }.toSet())
        assertEquals(listOf(EventKind.Disconnected), protocolLines(sessions, ProtocolFilter(errorsOnly = true)).map { it.event.kind })
        assertTrue(protocolLines(sessions, ProtocolFilter(technical = true)).any { it.event.kind == EventKind.BleWrite })
        assertFalse(protocolLines(sessions).any { it.event.kind == EventKind.BleWrite })
    }

    @Test
    fun theFirstCopyOfASessionWins() {
        val newer = session("a", monday, "Volcano", 0L to EventKind.Connected, 3_000L to EventKind.Error)
        val lines = protocolLines(listOf(newer) + sessions)
        assertEquals(1, lines.count { it.session.id == "a" && it.event.kind == EventKind.Connected })
        assertTrue(lines.any { it.event.kind == EventKind.Error })
    }

    @Test
    fun readsTheNewestDaysWithCurves() {
        fun summary(id: String, start: Long, curve: Boolean = true) = SessionSummary(
            id, "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 60_000L,
            SessionStats(durationSec = 60, heatingSec = 60, pumpSec = 0, pumpPhases = 0),
            hasCurve = curve,
        )
        val list = listOf(summary("b", tuesday), summary("c", tuesday - 3_600_000L), summary("a", monday), summary("old", monday - 86_400_000L, curve = false))
        assertEquals(listOf("b", "c") to true, protocolSessions(list, 1))
        assertEquals(listOf("b", "c", "a") to false, protocolSessions(list, 2))
    }

    @Test
    fun linesOfTheRunningSessionAreAddedToTheStoredOnes() {
        val stored = protocolLines(sessions)
        val running = session("live", tuesday + 60_000, "Volcano", 0L to EventKind.Connected, 900L to EventKind.ManualHeater)
        // A session synced from the other device may lie beside the running one in time
        val beside = session("live", tuesday - 200, "Volcano", 0L to EventKind.Connected, 400L to EventKind.ManualHeater)
        for (live in listOf(running, beside)) {
            val merged = mergedLines(protocolLines(listOf(live)), stored)
            assertEquals(protocolLines(listOf(live) + sessions).map { it.atMs }, merged.map { it.atMs })
            assertEquals(merged, merged.byDay().flatMap { it.second })
        }
        assertEquals(stored, mergedLines(emptyList(), stored))
        assertEquals(stored, mergedLines(stored, emptyList()))
        assertEquals(emptyList(), emptyList<ProtocolLine>().byDay())
    }

    @Test
    fun targetSpan() {
        val stats = SessionStats(durationSec = 60, heatingSec = 60, pumpSec = 0, pumpPhases = 0, targetSeconds = mapOf("205" to 10, "185" to 20), maxTarget = 205.0)
        assertEquals(185.0 to 205.0, stats.targetRange())
        assertEquals(190.0 to 190.0, stats.copy(targetSeconds = emptyMap(), maxTarget = 190.0).targetRange())
        assertNull(stats.copy(targetSeconds = emptyMap(), maxTarget = null).targetRange())
    }
}
