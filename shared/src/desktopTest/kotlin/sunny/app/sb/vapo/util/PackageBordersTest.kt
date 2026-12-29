package sunny.app.sb.vapo.util

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ROOT = "sunny.app.sb.vapo"

/**
 * Which package of `shared` may use which other one (inbox/vapo-app#175). The table "Package borders" in
 * docs/architecture.md says the same with the reasons, and [theDocsShowTheSameTable] keeps both equal.
 *
 * Every mention of another package in the code counts, not only imports: aliases, wildcards and names written out in
 * full as well. Comments do not count. What no name shows, for example a value of a foreign type that is only passed on,
 * is not seen.
 */
class PackageBordersTest {
    /** Package to what it may use. An entry with a dot allows only that one name of the package, as an exception. */
    private val allowed = mapOf(
        "util" to emptySet(),
        "protocol" to emptySet(),
        "storage" to emptySet(),
        "ble" to setOf("protocol"),
        "device" to setOf("ble", "protocol", "storage", "util"),
        "sim" to setOf("ble", "device", "protocol", "settings"),
        "workflow" to setOf("ble", "device", "history", "i18n", "settings", "storage", "util"),
        "history" to setOf("ble", "device", "i18n", "protocol", "storage", "util", "workflow"),
        "settings" to setOf(
            "app.AutoBackupSettings", "app.HoseSettings", "app.SafetySerializer", "app.SafetySettings", "app.TutorialSettings",
            "device", "history", "i18n", "storage", "workflow",
        ),
        "usage" to setOf("history", "settings", "storage", "util"),
        "i18n" to setOf("app", "ble", "device", "history", "settings", "storage", "util", "workflow"),
        "app" to setOf("ble", "device", "history", "i18n", "protocol", "settings", "sim", "storage", "usage", "util", "workflow"),
        "ui" to setOf("app", "ble", "device", "history", "i18n", "protocol", "settings", "sim", "storage", "usage", "util", "workflow"),
    )

    /** The folder of the repository, wherever the test was started. */
    private val repository = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    /** Texts are matched first, so that an address or a file type inside one does not start a comment and hide the code behind it. */
    private val textOrComment = Regex(""""{3}[\s\S]*?"{3}|"[^"\\\n]*+(?:\\.[^"\\\n]*+)*+"|/\*[\s\S]*?\*/|//[^\n]*""")

    private val packageLine = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE)
    private val mention = Regex("""\bsunny\.app\.sb\.vapo\.([\w*]+)(?:\.(\w+))?""")

    /** One mention of the package [to] (or of its [name]) in a file of the package [from]. */
    private data class Use(val from: String, val to: String, val name: String, val file: String) {
        /** The entry of the table that allows it, null = none. */
        fun entryIn(entries: Set<String>) = entries.firstOrNull { it == to || it == "$to.$name" }
    }

    private fun withoutComments(code: String) = textOrComment.replace(code) { if (it.value.startsWith("/")) " " else it.value }

    /** The package of a file as in the table; `ui.theme` counts as `ui`. */
    private fun packageOf(path: String, bare: String): String {
        val own = packageLine.find(bare)?.groupValues?.get(1).orEmpty()
        assertTrue(own.startsWith("$ROOT."), "$path: the package '$own' is not one below $ROOT")
        return own.removePrefix("$ROOT.").substringBefore('.')
    }

    private fun usesIn(path: String, code: String): List<Use> {
        val bare = withoutComments(code)
        val from = packageOf(path, bare)
        return mention.findAll(packageLine.replace(bare, ""))
            .map { Use(from, it.groupValues[1], it.groupValues[2], path) }
            .filter { it.to != from }.toList()
    }

    /** Every folder src/...Main, so that a new platform is checked as well. */
    private fun sourceSets(): List<String> {
        val sets = File(repository, "shared/src").list().orEmpty().filter { it.endsWith("Main") }
        assertTrue(sets.containsAll(listOf("commonMain", "androidMain", "desktopMain")), "source sets are missing, found $sets")
        return sets
    }

    private fun sources(): Map<String, String> = sourceSets().flatMap { set ->
        val folder = File(repository, "shared/src/$set/kotlin")
        val files = folder.walk().filter { it.extension == "kt" }.toList()
        assertTrue(files.isNotEmpty(), "no sources in $folder")
        files.map { "$set/${it.relativeTo(folder).invariantSeparatorsPath}" to it.readText() }
    }.toMap()

    private fun uses() = sources().flatMap { (path, code) -> usesIn(path, code) }

    /** Also the way a package without files, for example a renamed one, is noticed. */
    @Test
    fun everyPackageIsInTheTable() {
        val found = sources().map { (path, code) -> packageOf(path, withoutComments(code)) }
        assertEquals(
            allowed.keys.sorted(), found.distinct().sorted(),
            "Packages in the table and in the sources differ. A new package needs an entry here and in docs/architecture.md.",
        )
    }

    @Test
    fun noPackageUsesOneItMayNotKnow() {
        val wrong = uses().filter { it.entryIn(allowed[it.from].orEmpty()) == null }
        assertEquals(
            emptyList(), wrong.map { "${it.file}: ${it.from} uses ${it.to}.${it.name}" }.distinct(),
            "Not allowed, see \"Package borders\" in docs/architecture.md.",
        )
    }

    /** A direction nobody needs any more would let the next wrong import pass. */
    @Test
    fun theTableAllowsOnlyWhatIsUsed() {
        val used = uses().mapNotNull { use -> use.entryIn(allowed[use.from].orEmpty())?.let { use.from to it } }.toSet()
        val unused = allowed.flatMap { (from, entries) -> entries.map { from to it } }.filterNot { it in used }
        assertEquals(emptyList(), unused.map { (from, to) -> "$from no longer uses $to" }, "Remove it here and in docs/architecture.md.")
    }

    @Test
    fun theDocsShowTheSameTable() {
        val section = File(repository, "docs/architecture.md").readText().substringAfter("**Package borders**").substringBefore("\n**")
        val rows = Regex("""^\| `(\w+)` \| ([^|]*) \|""", RegexOption.MULTILINE).findAll(section).associate { row ->
            row.groupValues[1] to Regex("`([^`]+)`").findAll(row.groupValues[2]).map { it.groupValues[1] }.toSet()
        }
        assertEquals(allowed.toSortedMap(), rows.toSortedMap())
    }

    @Test
    fun everyWayToNameAPackageIsSeen() {
        val code = """
            package $ROOT.device
            import $ROOT.app.limitedTarget
            import $ROOT.ui.*
            import $ROOT.storage.TextStore as Store
            import $ROOT.device.HeatMode
            /* $ROOT.sim.InAComment */ // $ROOT.sim.InAComment
            val address = "https://example.org/*"; val full = $ROOT.history.RunLog()
            val inside = "${'$'}{$ROOT.workflow.count()}"
        """.trimIndent()
        assertEquals(
            listOf("app.limitedTarget", "ui.", "storage.TextStore", "history.RunLog", "workflow.count"),
            usesIn("Example.kt", code).map { "${it.to}.${it.name}" },
        )
    }
}
