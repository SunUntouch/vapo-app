package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class InstallSourceTest {
    @Test
    fun knownStoresAreRecognised() {
        assertEquals(InstallSource.F_DROID, installSourceOf("org.fdroid.fdroid"))
        assertEquals(InstallSource.F_DROID, installSourceOf("com.looker.droidify"))
        assertEquals(InstallSource.PLAY, installSourceOf("com.android.vending"))
        assertEquals(InstallSource.OBTAINIUM, installSourceOf("dev.imranr.obtainium"))
        assertEquals(InstallSource.OBTAINIUM, installSourceOf("dev.imranr.obtainium.fdroid"))
    }

    @Test
    fun everythingElseCountsAsInstalledByHand() {
        assertEquals(InstallSource.BY_HAND, installSourceOf(null))
        assertEquals(InstallSource.BY_HAND, installSourceOf("com.google.android.packageinstaller"))
        assertEquals(InstallSource.BY_HAND, installSourceOf("com.miui.packageinstaller"))
        assertEquals(InstallSource.BY_HAND, installSourceOf("com.android.chrome"))
    }
}
