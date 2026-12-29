package sunny.app.sb.vapo.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.Dimension
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The remembered window size and the minimum window size (inbox/vapo-app#117). */
class WindowMemoryTest {
    private fun memoryWith(json: String?): WindowMemory {
        val file = File(Files.createTempDirectory("vapo-window").toFile(), "window.json")
        if (json != null)
            file.writeText(json)
        return WindowMemory(file)
    }

    @Test
    fun firstStartOpensWithTheDefaultSize() {
        assertEquals(DpSize(480.dp, 900.dp), memoryWith(null).load().size)
    }

    @Test
    fun savedSizeAboveTheMinimumIsKept() {
        val state = memoryWith("""{"width":1280.0,"height":800.0,"maximized":true}""").load()
        assertEquals(DpSize(1280.dp, 800.dp), state.size)
        assertEquals(WindowPlacement.Maximized, state.placement)
    }

    /** `resources/formats/1.0.0/window.json`, written by that version (inbox/vapo-app#173). Such a file is never changed. */
    @Test
    fun theFileOfRelease100IsStillRead() {
        val written = checkNotNull(javaClass.getResource("/formats/1.0.0/window.json")).readText()
        assertEquals("""{"width":612.0,"height":980.0,"x":120.0,"y":80.0,"maximized":true}""", written)
        val state = memoryWith(written).load()
        assertEquals(DpSize(612.dp, 980.dp), state.size)
        assertEquals(WindowPlacement.Maximized, state.placement)
        // The position only counts on an attached screen, which a CI computer has not: the names in a new file show it
        val file = File(Files.createTempDirectory("vapo-window").toFile(), "window.json")
        WindowMemory(file).save(WindowState(size = DpSize(612.dp, 980.dp), position = WindowPosition(120.dp, 80.dp)))
        val now = Json.parseToJsonElement(file.readText()).jsonObject
        for ((name, value) in Json.parseToJsonElement(written).jsonObject - "maximized")
            assertEquals(value, now[name], name)
    }

    @Test
    fun savedSizeBelowTheMinimumIsRaisedToIt() {
        // e.g. saved by a version without a minimum size
        val state = memoryWith("""{"width":200.0,"height":300.0,"maximized":false}""").load()
        assertEquals(MIN_WINDOW_SIZE, state.size)
        assertEquals(DpSize(400.dp, 640.dp), state.size)
    }

    @Test
    fun onlyTheTooSmallSideIsRaised() {
        assertEquals(DpSize(400.dp, 900.dp), memoryWith("""{"width":350.0,"height":900.0}""").load().size)
        assertEquals(DpSize(700.dp, 640.dp), memoryWith("""{"width":700.0,"height":500.0}""").load().size)
    }

    @Test
    fun savedThenLoadedSizeBelowTheMinimumIsRaised() {
        val memory = memoryWith(null)
        memory.save(WindowState(size = DpSize(100.dp, 100.dp)))
        assertEquals(MIN_WINDOW_SIZE, memory.load().size)
    }

    @Test
    fun minimumInAwtUnitsFollowsTheScaleDifference() {
        // Windows: AWT scales like Compose, one dp is one AWT unit
        assertEquals(Dimension(400, 640), minimumAwtSize(density = 1.5f, awtScale = 1.5))
        assertEquals(Dimension(400, 640), minimumAwtSize(density = 1f, awtScale = 1.0))
        // AWT unscaled on a 2x screen: one dp is two AWT pixels
        assertEquals(Dimension(800, 1280), minimumAwtSize(density = 2f, awtScale = 1.0))
    }
}
