package sunny.app.sb.vapo.ui

/**
 * Who installed or last updated the app, so that the about dialog can say where updates come from
 * (inbox/vapo-app#108, decided for all apps in inbox/smart-sunrise#96). Read at runtime, as the same
 * APK goes to every way of installing it. Not a security check: adb can claim any name.
 */
enum class InstallSource {
    F_DROID,
    PLAY,
    OBTAINIUM,

    /** An APK opened by hand, adb, or anything unknown. These see the way to the releases, so nobody is left without. */
    BY_HAND,
}

/** Package names of F-Droid and the F-Droid clients that use its repository. */
private val FDROID_CLIENTS = setOf(
    "org.fdroid.fdroid",
    "org.fdroid.basic",
    "com.looker.droidify",
    "com.machiav3lli.fdroid",
)

/** Obtainium from GitHub and from F-Droid. */
private val OBTAINIUM_PACKAGES = setOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")

private const val PLAY_PACKAGE = "com.android.vending"

/** The source behind an installer's package name, which is null after adb and on some systems. */
fun installSourceOf(installer: String?): InstallSource = when (installer) {
    in FDROID_CLIENTS -> InstallSource.F_DROID
    PLAY_PACKAGE -> InstallSource.PLAY
    in OBTAINIUM_PACKAGES -> InstallSource.OBTAINIUM
    else -> InstallSource.BY_HAND
}
