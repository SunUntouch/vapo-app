package sunny.app.sb.vapo.ui

import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.test.Test
import kotlinx.coroutines.cancel

/** "Next" alone leads through the whole tour, and nothing behind the dimming can be used on the way. */
@OptIn(ExperimentalTestApi::class)
internal class TourNextTest : TourWalk() {
    @Test
    fun nextAloneLeadsThroughTheWholeTour() = looks.forEach { nextOnly(it, null); app.scope.cancel() }
}
