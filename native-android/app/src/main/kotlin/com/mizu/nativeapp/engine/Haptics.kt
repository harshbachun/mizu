package com.mizu.nativeapp.engine

import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * Mizu's vibrations, as plain timed pulses.
 *
 * Android's richer haptics (HapticFeedbackConstants ticks, predefined clicks,
 * primitives) need a modern actuator. Many phones, the Galaxy A52 among them,
 * have a coin motor with no amplitude control, no primitives and no
 * predefined effects: there the slider ticks were dropped silently and the
 * spill click was a faint fallback. A coin motor needs about 15–20 ms to spin
 * up enough to be felt, so strength comes from length here (and from
 * amplitude too where the motor has it).
 *
 * Touch feedback (slider, buttons) follows the phone's touch-vibration
 * switch and intensity. Game events (spill, calibrated) play as media, so they
 * are felt with the phone in a mount, like a game's rumble.
 */
object Haptics {
    enum class Kind(val timings: LongArray, val amplitudes: IntArray, val touch: Boolean) {
        /** The slider passing a 10 ml step. */
        TICK(longArrayOf(0, 18), intArrayOf(0, 110), true),
        /** The slider landing on a 50 ml mark. */
        MARK(longArrayOf(0, 32), intArrayOf(0, 190), true),
        /** The slider at either end. */
        END(longArrayOf(0, 55), intArrayOf(0, 255), true),
        /** A button press. */
        TAP(longArrayOf(0, 22), intArrayOf(0, 140), true),
        /** Water left the cup. */
        SPILL(longArrayOf(0, 80), intArrayOf(0, 255), false),
        /** Calibration done: two short pulses. */
        CALIBRATED(longArrayOf(0, 35, 80, 35), intArrayOf(0, 200, 0, 200), false),
    }

    private var vibrator: Vibrator? = null
    private var settings: ContentResolver? = null

    fun init(context: Context) {
        val app = context.applicationContext
        settings = app.contentResolver
        vibrator = if (Build.VERSION.SDK_INT >= 31) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") app.getSystemService(Vibrator::class.java)
    }

    /** What the motor can do, for the log. */
    fun describe(): String {
        val v = vibrator ?: return "no vibrator"
        if (!v.hasVibrator()) return "no vibrator"
        return if (v.hasAmplitudeControl()) "vibrator with amplitude control" else "vibrator without amplitude control (strength by length)"
    }

    fun play(kind: Kind) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        if (kind.touch && !touchEnabled()) return
        val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(kind.timings, kind.amplitudes, -1)
        else VibrationEffect.createWaveform(kind.timings, -1)
        if (Build.VERSION.SDK_INT >= 33) {
            val usage = if (kind.touch) VibrationAttributes.USAGE_TOUCH else VibrationAttributes.USAGE_MEDIA
            v.vibrate(effect, VibrationAttributes.createForUsage(usage))
        } else {
            val usage = if (kind.touch) AudioAttributes.USAGE_ASSISTANCE_SONIFICATION else AudioAttributes.USAGE_GAME
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(usage).build())
        }
    }

    /** The phone's "Touch interactions" vibration switch (performHapticFeedback honoured it; plain vibrations don't). */
    private fun touchEnabled() = settings?.let { Settings.System.getInt(it, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0 } ?: true
}
