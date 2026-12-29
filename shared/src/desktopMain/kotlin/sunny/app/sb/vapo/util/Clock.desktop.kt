package sunny.app.sb.vapo.util

/**
 * Optional fixed wall-clock time (epoch ms) from the system property `vapo.fixedNow`, read once.
 * Only the manual screenshot task sets it (inbox/vapo-app#70), so "Today", log times and dates are
 * the same on every run; without it the desktop uses the system clock as before.
 */
private val fixedNow: Long? = System.getProperty("vapo.fixedNow")?.toLongOrNull()

actual fun currentTimeMillis(): Long = fixedNow ?: System.currentTimeMillis()

/** The desktop JVM's monotonic clock (a PC does not deep-sleep while the app controls a device). */
actual fun realtimeMillis(): Long = System.nanoTime() / 1_000_000
