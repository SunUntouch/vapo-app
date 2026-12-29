// Lists of the resolved dependencies for the vulnerability scan (inbox/vapo-app#174): ./gradlew dependencyLists
//
// OSV-Scanner reads neither build scripts nor the version catalog, but it does read Gradle's lock file format. These tasks
// write the resolved versions, transitive ones included, in that format under build/. Real dependency locking would need the
// lock files committed and renewed with every update, and a build with outdated ones fails, F-Droid's too.
//
//   build/dependency-lists/shipped/<project>/gradle.lockfile   what goes into the APK and into the desktop installer
//   build/dependency-lists/build/<project>/gradle.lockfile     everything else: Gradle plugins, compilers, lint, tests
//
// The build script of the root project applies this file to every project.

import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult

/** Writes Maven coordinates as a Gradle lock file. An empty list fails, because a scan of nothing would be green. */
abstract class DependencyListTask : DefaultTask() {
    /** `group:name:version` of every package. */
    @get:Input
    abstract val packages: SetProperty<String>

    /** The name has to be gradle.lockfile, OSV-Scanner picks the format by it. */
    @get:OutputFile
    abstract val lockfile: RegularFileProperty

    @TaskAction
    fun write() {
        val lines = packages.get().sorted()
        if (lines.isEmpty()) throw GradleException("$path found no dependencies, the scan would check nothing")
        lockfile.get().asFile.writeText(lines.joinToString("\n", postfix = "\n") { "$it=$name" })
        logger.lifecycle("$path: ${lines.size} packages")
    }
}

/** All packages in the resolved graph of [configuration], as `group:name:version`. */
fun packagesOf(configuration: Configuration, failOnUnresolved: Boolean): Set<String> {
    val components = configuration.incoming.resolutionResult
    val unresolved = components.allDependencies.filterIsInstance<UnresolvedDependencyResult>().map { "${it.attempted}" }.distinct()
    if (unresolved.isNotEmpty()) {
        val message = "Not resolved in ${configuration.name}: ${unresolved.joinToString()}"
        if (failOnUnresolved) throw GradleException(message) else logger.warn(message)
    }
    return components.allComponents.mapNotNull { it.id as? ModuleComponentIdentifier }
        .mapTo(mutableSetOf()) { "${it.group}:${it.module}:${it.version}" }
}

// The code of :shared and its dependencies are part of both
val shippedClasspaths = mapOf(":androidApp" to "releaseRuntimeClasspath", ":desktopApp" to "jvmRuntimeClasspath")
// A renamed app would otherwise count as build only, where findings do not fail the scan
shippedClasspaths.keys.forEach { path ->
    if (rootProject.findProject(path) == null) throw GradleException("gradle/dependency-lists.gradle.kts: there is no project $path any more")
}
val shippedClasspath = shippedClasspaths[project.path]
val listFolder = rootProject.layout.buildDirectory.dir("dependency-lists")

val shippedDependencyList = shippedClasspath?.let { classpath ->
    tasks.register<DependencyListTask>("shippedDependencyList") {
        description = "Lists the dependencies that are shipped with the app."
        packages.set(provider { packagesOf(configurations.getByName(classpath), failOnUnresolved = true) })
        lockfile.set(listFolder.map { it.file("shipped/${project.name}/gradle.lockfile") })
    }
}

val buildDependencyList = tasks.register<DependencyListTask>("buildDependencyList") {
    description = "Lists the dependencies that only the build and the tests use."
    packages.set(provider {
        // The class path of the plugins is not among the configurations of the project
        val all = configurations.filter { it.isCanBeResolved } + listOf(project.buildscript.configurations.getByName("classpath"))
        val shipped = shippedClasspath?.let { packagesOf(configurations.getByName(it), failOnUnresolved = true) }.orEmpty()
        all.flatMapTo(mutableSetOf()) { packagesOf(it, failOnUnresolved = false) } - shipped
    })
    lockfile.set(listFolder.map { it.file("build/${project.name}/gradle.lockfile") })
}

tasks.register("dependencyLists") {
    group = "verification"
    description = "Writes the resolved dependencies to build/dependency-lists/ for the vulnerability scan (OSV-Scanner)"
    dependsOn(listOfNotNull(shippedDependencyList, buildDependencyList))
}
