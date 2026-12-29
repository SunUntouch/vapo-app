package sunny.app.sb.vapo

import android.content.Context
import android.content.pm.PackageManager
import sunny.app.sb.vapo.ui.InstallSource
import sunny.app.sb.vapo.ui.installSourceOf

/**
 * The source of this installation (inbox/vapo-app#108). A system that refuses to tell counts as
 * installed by hand. minSdk 31, so [PackageManager.getInstallSourceInfo] is always there.
 */
internal fun Context.installSource(): InstallSource {
    val installer = try {
        packageManager.getInstallSourceInfo(packageName).installingPackageName
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
    return installSourceOf(installer)
}
