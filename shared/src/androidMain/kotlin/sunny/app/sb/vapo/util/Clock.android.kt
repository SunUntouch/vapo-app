package sunny.app.sb.vapo.util

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

/** Time since boot including deep sleep. */
actual fun realtimeMillis(): Long = android.os.SystemClock.elapsedRealtime()
