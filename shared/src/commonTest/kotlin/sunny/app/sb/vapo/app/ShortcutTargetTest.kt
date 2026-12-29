package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Shortcut ids, retargeting of pinned shortcuts and the usage reports (inbox/vapo-app#84, #89). */
class ShortcutTargetTest {

    @Test
    fun idsRoundTripAndStayStable() {
        // Pinned shortcuts keep their ids across versions: these strings must not change
        assertEquals("voice", ShortcutTarget.Voice.id)
        assertEquals("connect_AA:BB", ShortcutTarget.Connect("AA:BB").id)
        assertEquals("wf_default-venty-session", ShortcutTarget.StartWorkflow("default-venty-session").id)
        listOf(ShortcutTarget.Voice, ShortcutTarget.Connect("AA:BB"), ShortcutTarget.StartWorkflow("x_y"))
            .forEach { assertEquals(it, ShortcutTarget.parse(it.id)) }
    }

    @Test
    fun unknownIdsAreNotParsed() {
        assertNull(ShortcutTarget.parse("connect_"))
        assertNull(ShortcutTarget.parse("wf_"))
        assertNull(ShortcutTarget.parse("other"))
        assertNull(ShortcutTarget.parse(""))
    }

    @Test
    fun retargetsOnlyPinnedShortcutsThatAreNotPublishedAndStillResolve() {
        val pinned = listOf("voice", "connect_A", "connect_GONE", "wf_w1", "wf_deleted", "connect_B", "foreign")
        val result = pinnedShortcutsToRetarget(
            pinnedIds = pinned,
            publishedIds = setOf("connect_B"),
            knownAddresses = setOf("A", "B"),
            workflowIds = setOf("w1"),
            voiceControl = true,
        )
        assertEquals(listOf(ShortcutTarget.Voice, ShortcutTarget.Connect("A"), ShortcutTarget.StartWorkflow("w1")), result)
    }

    @Test
    fun voiceIsNotRetargetedWhileVoiceControlIsOff() {
        val result = pinnedShortcutsToRetarget(listOf("voice"), emptySet(), emptySet(), emptySet(), voiceControl = false)
        assertEquals(emptyList(), result)
    }

    @Test
    fun reportsNewDevicesAndWorkflowStartsOnce() = runTest {
        val address = MutableStateFlow<String?>(null)
        val workflow = MutableStateFlow<String?>(null)
        val reports = mutableListOf<String>()
        backgroundScope.reportShortcutUsage(address, workflow) { reports += it.id }
        runCurrent()
        assertEquals(emptyList(), reports)

        address.value = "A"
        runCurrent()
        // The same device again (automatic reconnect keeps it active): nothing new
        address.value = "A"
        runCurrent()
        workflow.value = "w1"
        runCurrent()
        workflow.value = null
        runCurrent()
        // Another device, then the first one again after a disconnect, the workflow again
        address.value = "B"
        runCurrent()
        address.value = null
        runCurrent()
        address.value = "A"
        runCurrent()
        workflow.value = "w1"
        runCurrent()
        assertEquals(listOf("connect_A", "wf_w1", "connect_B", "connect_A", "wf_w1"), reports)
    }
}
