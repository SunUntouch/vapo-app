package sunny.app.sb.vapo.ui

import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.test.Test
import kotlinx.coroutines.cancel

/** Doing what the cards say leads through the whole tour. */
@OptIn(ExperimentalTestApi::class)
internal class TourDoingTest : TourWalk() {
    @Test
    fun doingWhatTheTourSaysLeadsThroughIt() = looks.forEach { doing(it, null); app.scope.cancel() }
}
