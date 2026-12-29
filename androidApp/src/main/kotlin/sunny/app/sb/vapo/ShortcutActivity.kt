package sunny.app.sb.vapo

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.ShortcutTarget

/**
 * Executes a launcher shortcut or quick settings tile action ([LauncherShortcuts.handle]) and then
 * shows [MainActivity] with a plain launch intent, without the action.
 *
 * Not exported and without intent filters, so only this app (and the launcher on its behalf, for
 * the app's own shortcuts) can start it: another app cannot switch the heater on or start a
 * workflow through it (inbox/vapo-app#84). It shows nothing (Theme.NoDisplay, so it has to finish
 * in [onCreate]), runs in its own task (empty task affinity) and stays out of the recent apps
 * (excludeFromRecents, noHistory), so a shortcut is never replayed from there.
 */
class ShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as VapoApplication
        // Cannot happen with excludeFromRecents; kept so a replayed intent can never act twice
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory && LauncherShortcuts.handle(intent, app)) {
            app.voiceRequested.value = true
            // Connect and workflow starts are reported where they happen (VapoApplication, #89); a
            // cold start reports once the settings (is the shortcut list on?) are loaded
            app.appScope.launch {
                app.ready.await()
                app.reportShortcutUsed(ShortcutTarget.Voice)
            }
        }
        // Opens the app like its icon does: brings a running task to the front, or starts it
        val open = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
