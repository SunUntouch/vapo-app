package sunny.app.sb.vapo.ui

import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.test.Test
import kotlinx.coroutines.cancel
import sunny.app.sb.vapo.app.TutorialSection

/** The section about the settings, which only runs on its own: with "next" alone and by doing what the cards say. */
@OptIn(ExperimentalTestApi::class)
internal class TourSettingsTest : TourWalk() {
    @Test
    fun nextAloneLeadsThroughTheSettings() = looks.forEach { nextOnly(it, TutorialSection.Settings); app.scope.cancel() }

    @Test
    fun doingWhatTheTourSaysLeadsThroughTheSettings() = looks.forEach { doing(it, TutorialSection.Settings); app.scope.cancel() }
}
