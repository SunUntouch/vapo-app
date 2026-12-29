package sunny.app.sb.vapo.desktop

import java.io.File

/**
 * Picks the desktop data folder (inbox/vapo-app#119). A pure function of the passed environment, so the
 * choice can be tested without touching the real one.
 *
 * Order:
 * 1. [dataDirProperty] (`-Dvapo.dataDir`), for tests with a scratch folder.
 * 2. Windows: `%APPDATA%\Vapo\data` (only Windows sets `APPDATA`).
 * 3. The old fallback `~/.vapo/data`, if it already exists, so earlier data is not left behind.
 * 4. Linux: `$XDG_DATA_HOME/vapo/data`, without the variable `~/.local/share/vapo/data`. A relative or
 *    empty `XDG_DATA_HOME` is ignored, as the XDG Base Directory spec asks.
 *
 * @param dataDirProperty value of the system property `vapo.dataDir`, or null
 * @param env environment variables (`System.getenv()`)
 * @param userHome the system property `user.home`
 * @param exists check whether a folder exists (replaced in tests)
 */
fun chooseDataDir(
    dataDirProperty: String?,
    env: Map<String, String>,
    userHome: String,
    exists: (File) -> Boolean = File::isDirectory,
): File {
    if (dataDirProperty != null) return File(dataDirProperty)
    env["APPDATA"]?.takeIf { it.isNotBlank() }?.let { return File(File(it, "Vapo"), "data") }
    val legacy = File(File(userHome, ".vapo"), "data")
    if (exists(legacy)) return legacy
    val xdgDataHome = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() && File(it).isAbsolute }
        ?.let(::File)
        ?: File(File(userHome, ".local"), "share")
    return File(File(xdgDataHome, "vapo"), "data")
}
