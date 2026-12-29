package sunny.app.sb.vapo.ui

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import sunny.app.sb.vapo.i18n.En
import kotlin.test.Test
import kotlin.test.assertEquals

/** The order and the time of the undo offers ([UndoDeletion], inbox/vapo-app#145). */
@OptIn(ExperimentalTestApi::class)
class UndoDeletionTest {
    private data class Deleted(val name: String, val at: Long)

    private var now = 1_000_000L
    private val deleted = MutableStateFlow<List<Deleted>>(emptyList())
    private val restored = mutableListOf<String>()
    private val snackbar = SnackbarHostState()
    private var pageOpen by mutableStateOf(true)

    private fun delete(name: String) = deleted.update { it + Deleted(name, now) }

    private fun onPage(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            if (pageOpen) {
                SnackbarHost(snackbar)
                UndoDeletion(
                    deleted, snackbar,
                    deletedAt = { it.at },
                    message = { it.name },
                    restore = { entry -> restored += entry.name; deleted.update { it - entry } },
                    forget = { entry -> deleted.update { it - entry } },
                    now = { now },
                )
            }
        }
        test()
    }

    private fun ComposeUiTest.offered(): String? {
        waitForIdle()
        return listOf("a", "b", "c", "d", "e", "f", "g", "h").firstOrNull { onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theLastDeletionIsOfferedFirstAlsoWhileAnOlderOneIsShown() = onPage {
        delete("a")
        assertEquals("a", offered())
        delete("b")
        assertEquals("b", offered())
        onNodeWithText(En.undo).performClick()
        assertEquals("a", offered())
        onNodeWithText(En.undo).performClick()
        assertEquals(null, offered())
        assertEquals(listOf("b", "a"), restored)
    }

    /** Eight messages of ten seconds take longer than a deletion used to be remembered. */
    @Test
    fun manyDeletionsAreAllOffered() = onPage {
        val names = listOf("a", "b", "c", "d", "e", "f", "g", "h")
        names.forEach(::delete)
        for (name in names.asReversed()) {
            assertEquals(name, offered())
            now += 10_000
            runOnIdle { snackbar.currentSnackbarData?.dismiss() }
        }
        assertEquals(null, offered())
        assertEquals(emptyList(), deleted.value)
        // Also a deletion long after the page was opened
        now += 600_000
        delete("a")
        assertEquals("a", offered())
    }

    @Test
    fun whatWasDeletedLongBeforeThePageOpensIsNotOffered() = onPage {
        delete("a")
        assertEquals("a", offered())
        pageOpen = false
        waitForIdle()
        now += UNDO_MAX_AGE_MS + 1
        delete("b")
        pageOpen = true
        assertEquals("b", offered())
        runOnIdle { snackbar.currentSnackbarData?.dismiss() }
        assertEquals(null, offered())
        assertEquals(emptyList(), deleted.value)
    }
}
