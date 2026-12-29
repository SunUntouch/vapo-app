package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sheet opens fully where half the window hides its buttons (inbox/vapo-app#158). */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class PageSheetTest {
    /** Whether the end of a sheet with 240 dp of content is inside a window of this size (1 px = 1 dp). */
    private fun endIsVisible(width: Int, height: Int, full: Boolean = false): Boolean {
        var visible = false
        runDesktopComposeUiTest(width, height) {
            setContent {
                ModalBottomSheet(onDismissRequest = {}, sheetState = rememberPageSheetState(full)) {
                    Column {
                        Spacer(Modifier.height(240.dp))
                        Text("end")
                    }
                }
            }
            waitForIdle()
            visible = onNodeWithText("end").fetchSemanticsNode().boundsInRoot.let { it.height > 0 && it.bottom <= height }
        }
        return visible
    }

    @Test
    fun aPhoneInLandscapeShowsTheWholeSheet() = assertEquals(true, endIsVisible(800, 360))

    @Test
    fun aHighWindowStartsAtHalfTheHeight() = assertEquals(false, endIsVisible(360, 500))

    @Test
    fun aSheetWithItsButtonsAtTheEndOpensFully() = assertEquals(true, endIsVisible(360, 500, full = true))
}
