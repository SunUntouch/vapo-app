package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.storage.InMemoryTextStore

/** Notes and ratings of sessions survive the repeated saves of a running session. */
class SessionNoteTest {

    @Test
    fun noteAndRatingSurviveASave() = runTest {
        val repo = SessionRepository(InMemoryTextStore(), this)
        val session = Session(id = "s1", address = "A", label = "Volcano", model = DeviceModel.VolcanoHybrid, startedAt = 1_000L, endedAt = 2_000L)
        repo.save(session)
        repo.annotate("s1", "  Lemon haze, great  ", 4)
        repo.save(session)
        val sum = repo.summaries.value.single()
        assertEquals("Lemon haze, great", sum.note)
        assertEquals(4, sum.rating)
    }
}
