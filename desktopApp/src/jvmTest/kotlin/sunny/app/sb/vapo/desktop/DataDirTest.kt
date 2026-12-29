package sunny.app.sb.vapo.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Choice of the desktop data folder (inbox/vapo-app#119). */
class DataDirTest {

    private val home = File("/home/tester").path
    private val nothingExists: (File) -> Boolean = { false }

    /** Absolute on every OS (a bare "/xdg" is not absolute on Windows, where the user also runs the tests). */
    private val xdg = File(System.getProperty("java.io.tmpdir"), "xdg").absolutePath

    @Test
    fun propertyWins() {
        val dir = chooseDataDir(
            dataDirProperty = "/tmp/scratch",
            env = mapOf("APPDATA" to "C:/Profile/AppData/Roaming", "XDG_DATA_HOME" to xdg),
            userHome = home,
            exists = { true },
        )
        assertEquals(File("/tmp/scratch"), dir)
    }

    @Test
    fun windowsUsesAppData() {
        val appData = "C:/Profile/AppData/Roaming"
        val dir = chooseDataDir(null, mapOf("APPDATA" to appData), home, nothingExists)
        assertEquals(File(File(appData, "Vapo"), "data"), dir)
    }

    @Test
    fun linuxUsesXdgDataHome() {
        val dir = chooseDataDir(null, mapOf("XDG_DATA_HOME" to xdg), home, nothingExists)
        assertEquals(File(xdg, "vapo/data"), dir)
    }

    @Test
    fun linuxWithoutXdgUsesLocalShare() {
        val dir = chooseDataDir(null, emptyMap(), home, nothingExists)
        assertEquals(File(home, ".local/share/vapo/data"), dir)
    }

    @Test
    fun relativeOrEmptyXdgIsIgnored() {
        val expected = File(home, ".local/share/vapo/data")
        assertEquals(expected, chooseDataDir(null, mapOf("XDG_DATA_HOME" to "relative/dir"), home, nothingExists))
        assertEquals(expected, chooseDataDir(null, mapOf("XDG_DATA_HOME" to ""), home, nothingExists))
    }

    @Test
    fun existingLegacyFolderWins() {
        val legacy = File(home, ".vapo/data")
        val dir = chooseDataDir(null, mapOf("XDG_DATA_HOME" to xdg), home) { it == legacy }
        assertEquals(legacy, dir)
    }
}
