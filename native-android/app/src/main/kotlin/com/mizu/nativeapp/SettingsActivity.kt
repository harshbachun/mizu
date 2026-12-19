package com.mizu.nativeapp

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import androidx.appcompat.app.AppCompatActivity
import com.mizu.nativeapp.engine.Chime
import com.mizu.nativeapp.engine.SPEED_LIMIT
import com.mizu.nativeapp.engine.Engine
import com.mizu.nativeapp.sensors.DriveSummary
import com.mizu.nativeapp.ui.Page
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Settings, opened from the title pill: drive history (each drive keeps its
 * own log), background tracking, the live log, and the version.
 */
class SettingsActivity : AppCompatActivity() {
    private lateinit var page: Page
    private var current: Page.Row? = null
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refreshCurrent()
            main.postDelayed(this, 2_000)
        }
    }
    private var shownDrives: List<Long> = emptyList()
    private var hadCurrent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        build()
    }

    override fun onStart() {
        super.onStart()
        Engine.uiStarted()
    }

    override fun onResume() {
        super.onResume()
        // A drive may have ended or been deleted while away
        if (Engine.recorder.list().map { it.id } != shownDrives || (Engine.recorder.current != null) != hadCurrent) build()
        main.post(tick)
    }

    override fun onPause() {
        main.removeCallbacks(tick)
        super.onPause()
    }

    override fun onStop() {
        Engine.uiStopped(tracking = DriveService.running)
        super.onStop()
    }

    private fun build() {
        page = Page(this, "Settings")
        val p = page

        // Drive history
        val drives = Engine.recorder.list()
        shownDrives = drives.map { it.id }
        val history = p.section("Drive history")
        current = null
        hadCurrent = Engine.recorder.current != null
        if (hadCurrent) {
            current = p.row(history, "Drive in progress", "…", icon = R.drawable.ic_car, accent = true) {
                startActivity(Intent(this, DriveActivity::class.java).putExtra(DriveActivity.EXTRA_CURRENT, true))
            }
            refreshCurrent()
        }
        for (d in drives) {
            p.row(history, whenText(d.start) + if (d.finished) "" else " · unfinished", oneLine(d.s, d.start, d.end), icon = R.drawable.ic_car) {
                startActivity(Intent(this, DriveActivity::class.java).putExtra(DriveActivity.EXTRA_ID, d.id))
            }
        }
        if (drives.isEmpty() && !hadCurrent) p.row(history, "No drives yet", "Drive with Mizu on and they'll show here.", icon = R.drawable.ic_car)
        p.footer("A drive starts above 10 km/h and ends after a minute stopped. Each keeps its own log from a minute before it started: open one to share it or save it as a file.")

        // Tracking
        val tracking = p.section("Tracking")
        val hasLocation = Engine.hasLocation(this)
        p.switchRow(tracking, "Keep tracking in the background", "Watch the cup and record drives with Mizu closed",
            R.drawable.ic_track, DriveService.enabled(this)) { on ->
            Engine.prefs.edit().putBoolean(DriveService.PREF_TRACK, on).apply()
            Engine.diag.log("Background tracking ${if (on) "allowed" else "turned off"} in Settings")
            if (on) DriveService.startIfWanted(this) else DriveService.stop(this)
        }
        if (!hasLocation) p.row(tracking, "Allow location", "Needed for speed, drives and background tracking",
            icon = R.drawable.ic_location, accent = true) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        p.footer("With Mizu closed or the screen off, it keeps watching the cup and recording drives, and shows a notification while it does. Stop it there any time; it also stops by itself after 10 minutes parked.")

        // Driving
        val driving = p.section("While driving")
        p.switchRow(driving, "Warning chime", "When water spills, and every second or so above $SPEED_LIMIT km/h",
            R.drawable.ic_sound, Chime.on) { on ->
            Engine.prefs.edit().putBoolean(Chime.PREF, on).apply()
            Engine.diag.log("Warning chime ${if (on) "on" else "off"} in Settings")
        }
        p.switchRow(driving, "Scenery", "The sky, road and windscreen behind the cup. Off: a plain background",
            R.drawable.ic_landscape, Engine.prefs.getBoolean(PREF_SCENERY, true)) { on ->
            Engine.prefs.edit().putBoolean(PREF_SCENERY, on).apply()
            Engine.diag.log("Scenery ${if (on) "on" else "off"} in Settings")
        }
        p.row(driving, "Controls dim above 10 km/h", "The buttons fade and ignore taps until you've stopped for 5 seconds.", icon = R.drawable.ic_dim)

        // Diagnostics
        val diag = p.section("Diagnostics")
        p.row(diag, "Live log", "Everything since Mizu started, with sensor readings", icon = R.drawable.ic_log) {
            startActivity(Intent(this, DriveActivity::class.java).putExtra(DriveActivity.EXTRA_LIVE, true))
        }

        // About
        val about = p.section("About")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        p.row(about, getString(R.string.app_name), value = version, icon = R.drawable.ic_info)
        p.footer("水 · keep every drop. Drive smoothly: the cup only spills when you don't.")
    }

    private fun refreshCurrent() {
        // A drive started or ended while this page is open
        if ((Engine.recorder.current != null) != hadCurrent) { build(); return }
        val row = current ?: return
        val c = Engine.recorder.current ?: return
        val text = synchronized(Engine.lock) { oneLine(c.s, c.id, System.currentTimeMillis()) }
        row.set(subtitle = "Started ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(c.id))} · $text")
    }

    companion object {

        /** "Today 14:05", "Yesterday 18:20", "Sat 13 Dec, 18:20". */
        fun whenText(t: Long): String {
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
            return when {
                DateUtils.isToday(t) -> "Today $time"
                DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS) -> "Yesterday $time"
                else -> SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(t))
            }
        }

        fun duration(seconds: Double): String = when {
            seconds < 60 -> "${seconds.roundToInt()} s"
            seconds < 3600 -> "${(seconds / 60).roundToInt()} min"
            else -> "${floor(seconds / 3600).toInt()} h ${((seconds % 3600) / 60).roundToInt()} min"
        }

        fun mlText(ml: Double) = if (ml < 0.1) "<0.1 ml" else if (ml < 10) "%.1f ml".format(ml) else "${ml.roundToInt()} ml"

        /** "4.5 km · 12 min · peak 0.42 g · 2 spills" */
        fun oneLine(s: DriveSummary, start: Long, end: Long): String {
            val peak = maxOf(s.brake, s.accel, s.side)
            val spills = if (s.spills == 0) "no spills" else "${s.spills} spill${if (s.spills > 1) "s" else ""} (${mlText(s.ml)})"
            return "%.1f km · %s · peak %.2f g · %s".format(s.km, duration(s.seconds), peak, spills)
        }
    }
}
