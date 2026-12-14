package com.mizu.nativeapp.ui

import android.os.SystemClock
import android.util.Log
import java.util.Locale

/**
 * Diagnostics: a timestamped event log and frame-time stats. The log is shown
 * in Settings (live log, and each saved drive's own log), and mirrored to
 * Logcat under the tag "Mizu" (`adb logcat -s Mizu`). Written from the engine,
 * sensor and UI threads, so every access is synchronized.
 */
class Diag {
    enum class Kind { EVENT, INFO, WARN, ERROR }
    class Entry(val t: Double, val kind: Kind, val msg: String)

    private val start = SystemClock.elapsedRealtime()
    private val entries = ArrayList<Entry>()
    /** Told about every entry (the drive recorder keeps them with the drive). */
    var onEntry: ((Kind, String) -> Unit)? = null
    /** Frame times, ms, last 120 frames. */
    private val frames = DoubleArray(120)
    private var frameN = 0
    private var slowSince = 0
    private var lastSlowLog = 0.0
    var physMs = 0.0
        private set

    fun now() = (SystemClock.elapsedRealtime() - start) / 1000.0

    @Synchronized fun entries(): List<Entry> = ArrayList(entries)

    @Synchronized fun log(msg: String, kind: Kind = Kind.EVENT) {
        if (entries.size >= 300) entries.removeAt(0)
        entries.add(Entry(now(), kind, msg))
        when (kind) {
            Kind.ERROR -> Log.e(TAG, msg)
            Kind.WARN -> Log.w(TAG, msg)
            else -> Log.i(TAG, msg)
        }
        onEntry?.invoke(kind, msg)
    }

    /** One drawn frame: its interval and the physics time inside it. */
    @Synchronized fun frame(dtMs: Double, phys: Double) {
        frames[frameN % frames.size] = dtMs
        frameN++
        physMs = phys
        // Slow frames: log at most one line a second, counting the rest
        if (dtMs > 40 && frameN > 30) {
            val t = now()
            if (t - lastSlowLog > 1) {
                log("Slow frame ${dtMs.toInt()} ms" + if (slowSince > 0) " (+$slowSince more since last)" else "", Kind.WARN)
                lastSlowLog = t
                slowSince = 0
            } else slowSince++
        }
    }

    /** Mean and 95th percentile frame time, ms. */
    @Synchronized fun frameStats(): Pair<Double, Double> {
        val n = minOf(frameN, frames.size)
        if (n == 0) return 0.0 to 0.0
        val a = frames.copyOf(n).sorted()
        return a.average() to a[(n * 0.95).toInt().coerceAtMost(n - 1)]
    }

    @Synchronized fun text(stats: List<Pair<String, String>>): String = buildString {
        append("Mizu Native diagnostics\n")
        for ((k, v) in stats) append("$k: $v\n")
        append('\n')
        for (e in entries) append(String.format(Locale.US, "%8.2f  %-5s %s\n", e.t, e.kind.name.lowercase(), e.msg))
    }

    @Synchronized fun clear() = entries.clear()

    companion object { const val TAG = "Mizu" }
}
