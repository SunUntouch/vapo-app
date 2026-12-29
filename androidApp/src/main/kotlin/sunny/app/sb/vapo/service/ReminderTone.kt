package sunny.app.sb.vapo.service

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import sunny.app.sb.vapo.systemLog

/**
 * The short reminder while a workflow waits for "continue" (e.g. a forgotten balloon): a double
 * beep on the notification volume plus a short vibration.
 *
 * The notification stream follows the phone's sound mode: in silent or vibrate mode only the
 * vibration remains, and Do Not Disturb mutes it like any notification sound.
 */
object ReminderTone {
    private const val TAG = "ReminderTone"
    private const val TONE_MS = 350
    private const val VOLUME = 80

    @Suppress("MagicNumber") // vibration pattern and release margin in ms
    fun play(context: Context) {
        systemLog.note(TAG, "reminder")
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, VOLUME)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, TONE_MS)
            // Release after the tone; a ToneGenerator holds an audio resource
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, TONE_MS + 200L)
        } catch (e: RuntimeException) {
            // No audio available (e.g. some emulators): the vibration still reminds
            systemLog.failure(TAG, "Tone not available", e)
        }
        try {
            context.getSystemService(Vibrator::class.java)
                ?.takeIf { it.hasVibrator() }
                ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 120, 120), -1))
        } catch (e: RuntimeException) {
            systemLog.failure(TAG, "Vibration not available", e)
        }
    }
}
