package com.mizu.nativeapp.engine

import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

/** The gauge turns red and the chime starts here, km/h. */
const val SPEED_LIMIT = 110
/** Over the limit until the speed drops below this, so it doesn't flicker on and off at 110. */
const val SPEED_CLEAR = 107
/** Seconds between chimes while over the limit. */
const val CHIME_EVERY = 1.2

/**
 * Over-the-limit warning: chimes as the speed reaches the limit, then every
 * CHIME_EVERY seconds until it drops below SPEED_CLEAR. Unknown speed (-1) counts as under.
 * The same as the web app's `SpeedWarning` in `chime.ts`.
 */
class SpeedWarning {
    var over = false
        private set
    private var wait = 0.0

    /** `kmh` as shown on the gauge; `dt` in seconds. True when a chime should play now. */
    fun step(kmh: Int, dt: Double): Boolean {
        if (kmh < SPEED_CLEAR) { over = false; return false }
        if (!over) {
            if (kmh < SPEED_LIMIT) return false
            over = true
            wait = 0.0
        }
        wait -= dt
        if (wait > 0) return false
        wait = CHIME_EVERY
        return true
    }
}

/**
 * Mizu's warning chime: two soft tones, high then low (B5 → G5), made in code
 * (no sound file), the same as the web app's. Played when water spills and,
 * repeating, over the speed limit; only while Mizu is on screen, and only when
 * the Settings switch is on. It follows the media volume.
 */
object Chime {
    const val PREF = "sounds"
    private const val RATE = 44100
    private val NOTES = doubleArrayOf(987.77, 0.0, 783.99, 0.22) // Hz, start s
    private const val DECAY = 0.6

    private var prefs: SharedPreferences? = null
    private var track: AudioTrack? = null

    val on get() = prefs?.getBoolean(PREF, true) ?: true

    /** The chime as 16-bit samples: each note a pure tone with a quiet octave, a 6 ms attack, fading to -60 dB over DECAY. */
    fun samples(rate: Int = RATE): ShortArray {
        val len = ((NOTES[3] + DECAY + 0.02) * rate).toInt()
        val out = DoubleArray(len)
        val k = ln(1000.0) / DECAY
        for (i in NOTES.indices step 2) {
            val hz = NOTES[i]
            val from = (NOTES[i + 1] * rate).toInt()
            for (j in 0 until min(len - from, (DECAY * rate).toInt())) {
                val t = j.toDouble() / rate
                val env = min(1.0, t / 0.006) * exp(-k * t)
                out[from + j] += env * (sin(2 * PI * hz * t) + 0.12 * sin(4 * PI * hz * t))
            }
        }
        return ShortArray(len) { (out[it] * 0.35 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
    }

    fun init(p: SharedPreferences) {
        prefs = p
    }

    fun play() {
        if (!on) return
        try {
            val t = track ?: build().also { track = it }
            t.stop()
            t.reloadStaticData()
            t.play()
        } catch (_: Exception) {
            // No audio output available: stay quiet rather than crash the game loop
            track?.release(); track = null
        }
    }

    private fun build(): AudioTrack {
        val pcm = samples()
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .also { it.write(pcm, 0, pcm.size) }
    }
}
