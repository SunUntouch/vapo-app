import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // Consumes the startup profile of :baselineprofile into the release build (inbox/vapo-app#72)
    alias(libs.plugins.baselineprofile)
    // Static analysis: ./gradlew :androidApp:detekt, rules in config/detekt/detekt.yml (inbox/vapo-app#76)
    alias(libs.plugins.detekt)
}

/**
 * `-PvapoDebugInPlace`: the debug build keeps the application ID and the name of the release, so it replaces a debug build
 * that was installed before the ".debug" suffix existed and keeps its data (docs/development.md, "Debug and release side by side").
 */
val debugInPlace: Boolean = providers.gradleProperty("vapoDebugInPlace").map { it != "false" }.getOrElse(false)

/**
 * Values for signing the release, from a properties file outside the repository; null without one, then the release APK
 * is unsigned, as F-Droid and CI build it. The path comes from the Gradle property `vapoSigningProperties` or the
 * environment variable `VAPO_SIGNING_PROPERTIES`. A path that leads nowhere is an error, not a silent unsigned build.
 */
fun loadReleaseSigning(): Properties? {
    val path = providers.gradleProperty("vapoSigningProperties")
        .orElse(providers.environmentVariable("VAPO_SIGNING_PROPERTIES"))
        .orNull?.takeIf { it.isNotBlank() } ?: return null
    val file = rootProject.file(path).canonicalFile
    if (!file.isFile) throw GradleException("Release signing: $file does not exist")
    if (file.startsWith(rootDir.canonicalFile))
        throw GradleException("Release signing: $file is inside the repository, keep it and the key outside")
    val values = Properties().apply { file.inputStream().use(::load) }
    val missing = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").filter { values.getProperty(it).isNullOrBlank() }
    if (missing.isNotEmpty()) throw GradleException("Release signing: $file has no value for ${missing.joinToString()}")
    // A relative path counts from the properties file, so both can move together
    val store = file.parentFile.resolve(values.getProperty("storeFile"))
    if (!store.isFile) throw GradleException("Release signing: key store $store does not exist (write the path with /)")
    if (store.canonicalFile.startsWith(rootDir.canonicalFile))
        throw GradleException("Release signing: key store $store is inside the repository, keep it outside")
    values.setProperty("storeFile", store.path)
    return values
}

android {
    lint {
        // Zero warnings is the state to keep (inbox/vapo-app#76): a new one breaks the build. No baseline file.
        warningsAsErrors = true
        abortOnError = true
        // Also check the code of :shared
        checkDependencies = true
        // "A newer version exists" depends on the day of the build, the maintenance round handles it
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // Same for checks that read the Google Play SDK Index over the network or compare with the
        // newest API level AGP knows: they can turn red on a day without a commit. Still reported.
        informational += setOf(
            "OutdatedLibrary", "RiskyLibrary", "PlaySdkIndexGenericIssues", "PlaySdkIndexNonCompliant",
            "PlaySdkIndexVulnerability", "OldTargetApi",
        )
    }
    namespace = "sunny.app.sb.vapo"
    compileSdk = 37

    defaultConfig {
        // Differs from the namespace on purpose: the application ID follows the GitHub repo (F-Droid
        // convention, fixed for good from 1.0), the Kotlin packages stay as they are (inbox/vapo-app#22, #61).
        applicationId = "io.github.sununtouch.vapocontrol"
        minSdk = 31
        targetSdk = 37
        // The only place that holds the version. Plain values, because F-Droid (UpdateCheckData) and the desktop app read
        // them from this file as text. versionCode = major * 10000 + minor * 100 + patch; checkVersion compares.
        versionCode = 10000
        versionName = "1.0.0"
        manifestPlaceholders["appLabel"] = "Vapo Control"
    }

    // F-Droid's build server deletes this block and every line that sets a signing config before it builds. Keep the
    // block and that line in this simple form, so the rest still compiles (inbox/vapo-app#66).
    signingConfigs {
        loadReleaseSigning()?.let { signing ->
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Its own app beside the release, with a name short enough for the launcher
            if (!debugInPlace) {
                applicationIdSuffix = ".debug"
                manifestPlaceholders["appLabel"] = "Vapo Debug"
            }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            // R8 shrinks, optimizes and obfuscates the code; unused resources go too (inbox/vapo-app#22).
            // The libraries bring their own keep rules (kotlinx.serialization, Compose, AndroidX);
            // proguard-rules.pro only holds what the app itself needs on top.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // BuildConfig.DEBUG: only a debug build writes Bluetooth data to logcat (AppLog.kt)
        buildConfig = true
    }

    // AGP otherwise writes an encrypted dependency report (readable only by Google) into the APK
    // signing block and the bundle. F-Droid rejects that block, and it is not needed for GitHub APKs
    // either (inbox/vapo-app#120, #66).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// Static analysis (detekt, inbox/vapo-app#76)
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    basePath.set(rootProject.projectDir)
}

dependencies {
    detektPlugins(libs.detekt.compose.rules)
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.compose.material3)
    // QR code scanning (Apache 2.0)
    implementation(libs.zxing.android.embedded)
    // Installs the baseline profile on devices without Play Store profile delivery (sideload, F-Droid)
    implementation(libs.androidx.profileinstaller)
    // Generator of the baseline profile (needs an emulator or device, see docs/development.md)
    baselineProfile(project(":baselineprofile"))
}

// ---------------------------------------------------------------------------------------------------------
// Version check (inbox/vapo-app#66)
// ---------------------------------------------------------------------------------------------------------

/**
 * Fails when the version code does not follow from the version name, or when a reader of the build script as text (F-Droid's
 * update check, desktopApp/build.gradle.kts) would find another version than the one in the APK.
 */
@CacheableTask
abstract class CheckVersionTask : DefaultTask() {
    /** Version code as Android gets it. */
    @get:Input
    abstract val versionCode: Property<Int>

    /** Version name as Android gets it. */
    @get:Input
    abstract val versionName: Property<String>

    /** The build script that holds the version. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val buildScript: RegularFileProperty

    /** Report of the last successful run; makes the task up to date while nothing changes. */
    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val name = versionName.get()
        val code = versionCode.get()
        val parts = Regex("""(\d+)\.(\d{1,2})\.(\d{1,2})""").matchEntire(name)?.destructured
            ?: throw GradleException("versionName '$name' is not major.minor.patch")
        val expected = parts.let { (major, minor, patch) -> major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt() }
        if (code != expected) throw GradleException("versionCode $code does not fit versionName $name, expected $expected")
        // The same patterns as in F-Droid's UpdateCheckData
        val text = buildScript.get().asFile.readText()
        val asText = listOf("""versionCode\s*=\s*(\d+)""", """versionName\s*=\s*"([^"]+)"""")
            .map { pattern -> Regex(pattern).findAll(text).map { it.groupValues[1] }.toList() }
        if (asText != listOf(listOf("$code"), listOf(name)))
            throw GradleException("Read as text, the build script has the version $asText instead of [[$code], [$name]]")
        report.get().asFile.writeText("$name $code\n")
    }
}

val checkVersion = tasks.register<CheckVersionTask>("checkVersion") {
    group = "verification"
    description = "Checks that version name, version code and what F-Droid and the desktop app read belong together."
    versionCode.set(provider { android.defaultConfig.versionCode })
    versionName.set(provider { android.defaultConfig.versionName })
    buildScript.set(layout.projectDirectory.file("build.gradle.kts"))
    report.set(layout.buildDirectory.file("reports/version.txt"))
}

// Part of every build of the app, so CI and the night run need no extra task
tasks.named("preBuild") { dependsOn(checkVersion) }

// ---------------------------------------------------------------------------------------------------------
// Permission allowlist check (inbox/vapo-app#109). Self-contained on purpose so other projects can copy this
// section as it is (smart-sunrise#97): the task class, its registration and the hook into `check`.
// ---------------------------------------------------------------------------------------------------------

/**
 * Compares the `<uses-permission>` and `<uses-permission-sdk-23>` elements of a merged manifest with an
 * allowlist file, including their `usesPermissionFlags` and `maxSdkVersion` attributes.
 *
 * The merged manifest holds what libraries add through the manifest merger, so this catches a permission
 * that a dependency update slips in. A permission that is new or whose attributes changed fails the task;
 * an allowlist entry the manifest no longer has is only a warning.
 *
 * Allowlist format: one entry per line, `<name> [sdk23] [attribute=value ...]`; `#` starts a comment and
 * `${applicationId}` is replaced with [applicationId].
 */
@CacheableTask
abstract class CheckPermissionsTask : DefaultTask() {
    /** Merged manifest of the variant (`SingleArtifact.MERGED_MANIFEST`). */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    /** The allowlist file kept in the repository. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val allowlist: RegularFileProperty

    /** Application ID of the variant, replaces `${applicationId}` in the allowlist. */
    @get:Input
    abstract val applicationId: Property<String>

    /** Report of the last successful run; makes the task up to date while nothing changes. */
    @get:OutputFile
    abstract val report: RegularFileProperty

    /** One permission element: name plus the attributes that matter (sorted, so order does not count). */
    private data class Entry(val key: String, val attributes: List<String>) {
        override fun toString() = (listOf(key) + attributes).joinToString(" ")
    }

    @TaskAction
    fun check() {
        val actual = readManifest(mergedManifest.get().asFile)
        val allowed = readAllowlist(allowlist.get().asFile)
        val listPath = allowlist.get().asFile.name

        val errors = actual.mapNotNull { (key, entry) ->
            val expected = allowed[key]
            when {
                expected == null -> "  new:     $entry"
                expected != entry -> "  changed: $entry\n           (allowlist: $expected)"
                else -> null
            }
        }
        (allowed.keys - actual.keys).forEach { key ->
            logger.warn("Permission check: '${allowed.getValue(key)}' is in $listPath but no longer in the " +
                "merged manifest; remove it from the list.")
        }
        if (errors.isNotEmpty()) {
            throw GradleException(
                "The merged manifest has permissions that are not in the allowlist " +
                    "${allowlist.get().asFile.path}:\n${errors.joinToString("\n")}\n" +
                    "Find the source in build/intermediates/manifest_merge_blame_file/. If the permission is " +
                    "wanted, add it to the allowlist with a comment on why; otherwise remove it, e.g. with " +
                    "tools:node=\"remove\" in the app manifest.",
            )
        }
        report.get().asFile.writeText(actual.values.joinToString("\n", postfix = "\n") { it.toString() })
    }

    private fun readManifest(file: File): Map<String, Entry> {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(file).documentElement
        val children = root.childNodes
        return (0 until children.length).asSequence()
            .map { children.item(it) }
            .filterIsInstance<org.w3c.dom.Element>()
            .filter { it.tagName == "uses-permission" || it.tagName == "uses-permission-sdk-23" }
            .map { element ->
                val name = element.getAttributeNS(androidNs, "name")
                val key = if (element.tagName == "uses-permission-sdk-23") "$name sdk23" else name
                val attributes = listOf("usesPermissionFlags", "maxSdkVersion")
                    .filter { element.hasAttributeNS(androidNs, it) }
                    .map { "$it=${element.getAttributeNS(androidNs, it)}" }
                Entry(key, attributes.sorted())
            }
            .associateBy { it.key }
    }

    private fun readAllowlist(file: File): Map<String, Entry> =
        file.readLines()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                val tokens = line.replace("\${applicationId}", applicationId.get()).split(Regex("\\s+"))
                val name = tokens.first()
                val sdk23 = "sdk23" in tokens.drop(1)
                val attributes = tokens.drop(1).filter { it != "sdk23" }.sorted()
                Entry(if (sdk23) "$name sdk23" else name, attributes)
            }
            .associateBy { it.key }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val taskName = "check${variant.name.replaceFirstChar { it.uppercase() }}Permissions"
        tasks.register<CheckPermissionsTask>(taskName) {
            group = "verification"
            description = "Checks the permissions of the merged ${variant.name} manifest against the allowlist."
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            allowlist.set(layout.projectDirectory.file("permissions-allowlist.txt"))
            applicationId.set(variant.applicationId)
            report.set(layout.buildDirectory.file("reports/permissions/${variant.name}.txt"))
        }
    }
}

tasks.named("check") { dependsOn("checkReleasePermissions") }
