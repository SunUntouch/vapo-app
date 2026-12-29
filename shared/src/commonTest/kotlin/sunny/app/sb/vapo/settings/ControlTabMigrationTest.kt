package sunny.app.sb.vapo.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.storage.VapoJson

/** The control card lost its "workflows" part (#58): old files stay readable and land on the balloon. */
class ControlTabMigrationTest {

    @Test
    fun savedWorkflowsTabBecomesBalloon() {
        // A settings file of v0.57.0 with the workflows part chosen
        val old = VapoJson.decodeFromString<AppSettings>("""{"controlTab":"Workflows","designVersion":1}""")
        assertEquals(ControlTab.Workflows, old.controlTab)
        val migrated = old.migrateDesign()
        assertEquals(ControlTab.Balloon, migrated.controlTab)
        assertEquals(DESIGN_VERSION, migrated.designVersion)
    }

    @Test
    fun hoseStaysHose() {
        val old = VapoJson.decodeFromString<AppSettings>("""{"controlTab":"Hose","designVersion":1}""")
        assertEquals(ControlTab.Hose, old.migrateDesign().controlTab)
    }

    @Test
    fun theEmberStepDoesNotRunAgain() {
        // Version 1 already migrated; the old green chosen again afterwards must survive the step to 2
        val chosenGreen = AppSettings(
            theme = ThemeSettings(primary = "#E0632B", secondary = "#4E8A5A", tertiary = "#3A7BD5"),
            designVersion = 1,
        )
        assertEquals("#4E8A5A", chosenGreen.migrateDesign().theme.secondary)
    }

    @Test
    fun currentFilesAreLeftAlone() {
        val current = AppSettings(controlTab = ControlTab.Workflows, designVersion = DESIGN_VERSION)
        assertEquals(current, current.migrateDesign())
    }
}
