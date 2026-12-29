package sunny.app.sb.vapo

import android.util.Log
import sunny.app.sb.vapo.util.SystemLog

/** The way into logcat. Only a debug build writes details there, see [SystemLog]. */
val systemLog = SystemLog(detailed = BuildConfig.DEBUG) { tag, text, warning ->
    if (warning) Log.w(tag, text) else Log.i(tag, text)
}
