package sunny.app.sb.vapo.util

/** Wall-clock time in milliseconds since 1970 (for "last used" of workflows). */
expect fun currentTimeMillis(): Long

/**
 * Milliseconds of a monotonic clock that **keeps running while the CPU sleeps** (screen off).
 * Used for the length of workflow steps and recordings: a clock that stops in deep sleep (like
 * `System.nanoTime` on Android) would let a pump step run far too long. Never jumps with the wall clock.
 */
expect fun realtimeMillis(): Long
