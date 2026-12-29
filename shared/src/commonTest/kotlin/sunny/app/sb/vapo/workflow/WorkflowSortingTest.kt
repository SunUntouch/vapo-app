package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.nameComparator
import sunny.app.sb.vapo.settings.WorkflowSort

/** Sorting of the workflow list: language rules for names, device and duration keys, direction. */
class WorkflowSortingTest {

    private val a = Workflow(name = "Zirbe", model = DeviceModel.Venty, steps = listOf(WorkflowStep.Wait(30)))
    private val b = Workflow(name = "ähnlich", model = null, steps = listOf(WorkflowStep.Wait(10)))
    private val c = Workflow(name = "Birne", model = DeviceModel.VolcanoHybrid, steps = listOf(WorkflowStep.Wait(20)))
    private val list = listOf(a, b, c)
    private val de = nameComparator("de")

    private fun names(sort: WorkflowSort, desc: Boolean = false) = sortWorkflows(list, sort, desc, de).map { it.name }

    @Test
    fun sortsByLanguageRulesAndKeys() {
        assertEquals(listOf("Zirbe", "ähnlich", "Birne"), names(WorkflowSort.Custom))
        // Collator: "ä" sorts next to "a", lower case does not go after "Z"
        assertEquals(listOf("ähnlich", "Birne", "Zirbe"), names(WorkflowSort.Name))
        assertEquals(listOf("Zirbe", "Birne", "ähnlich"), names(WorkflowSort.Name, desc = true))
        assertEquals(listOf("ähnlich", "Birne", "Zirbe"), names(WorkflowSort.Duration))
        // Device order follows the enum, "all devices" last
        val expected = listOf(a, c).sortedBy { it.model!!.ordinal }.map { it.name } + "ähnlich"
        assertEquals(expected, names(WorkflowSort.Device))
    }
}
