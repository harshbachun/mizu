package com.mizu.nativeapp

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.TextView
import android.widget.Toast
import com.mizu.nativeapp.engine.Engine
import com.mizu.nativeapp.engine.SavedDrive
import com.mizu.nativeapp.sensors.DriveSummary
import com.mizu.nativeapp.ui.Page
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One drive: its summary and its full log, with Share and Save (a text file
 * in Downloads/Mizu). Also shows the drive in progress, and the live log
 * (everything since Mizu started, with current readings).
 */
class DriveActivity : Activity() {
    private lateinit var page: Page
    private var logView: TextView? = null
    private var statsRows: List<Page.Row> = emptyList()
    private var shownLines = -1
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refreshLive()
            main.postDelayed(this, 1_000)
        }
    }
    private var drive: SavedDrive? = null
    private val live get() = intent.getBooleanExtra(EXTRA_LIVE, false)
    private val inProgress get() = intent.getBooleanExtra(EXTRA_CURRENT, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        when {
            live -> buildLive()
            inProgress -> buildCurrent()
            else -> {
                val id = intent.getLongExtra(EXTRA_ID, -1)
                val d = Engine.recorder.list().firstOrNull { it.id == id }
                if (d == null) { finish(); return }
                drive = d
                buildSaved(d)
            }
        }
    }

    override fun onStart() { super.onStart(); Engine.uiStarted() }
    override fun onStop() { Engine.uiStopped(tracking = DriveService.running); super.onStop() }
    override fun onResume() { super.onResume(); if (live || inProgress) main.post(tick) }
    override fun onPause() { main.removeCallbacks(tick); super.onPause() }

    // ------------------------------------------------------------------ pages

    private fun buildSaved(d: SavedDrive) {
        page = Page(this, SettingsActivity.whenText(d.start), "Settings")
        summary(d.s, d.start, d.end, d.fillMl, d.finished)
        val log = Engine.recorder.log(d.id)
        actions(header(d.start) + "${d.s}\n\n" + log, fileName(d.start), delete = d.id)
        logSection(log)
    }

    private fun buildCurrent() {
        val c = Engine.recorder.current ?: run { finish(); return }
        page = Page(this, "Drive in progress", "Settings")
        statsRows = summary(c.s, c.id, System.currentTimeMillis(), c.fillMl, true)
        actions(null, fileName(c.id), delete = null)
        logSection("")
        refreshLive()
    }

    private fun buildLive() {
        page = Page(this, "Live log", "Settings")
        val card = page.section("Now")
        statsRows = Engine.stats().map { (k, v) -> page.row(card, k, value = v) }
        actions(null, "mizu-log-${stamp(System.currentTimeMillis())}.txt", delete = null)
        logSection("")
        refreshLive()
    }

    private fun summary(s: DriveSummary, start: Long, end: Long, fillMl: Int, finished: Boolean): List<Page.Row> {
        val p = page
        val card = p.section(null)
        val day = SimpleDateFormat("EEEE d MMMM yyyy", Locale.getDefault()).format(Date(start))
        val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
        val rows = listOf(
            p.row(card, day, value = "${clock.format(Date(start))}–${clock.format(Date(end))}"),
            p.row(card, "Distance", value = "%.1f km".format(s.km)),
            p.row(card, "Time driving", value = SettingsActivity.duration(s.seconds)),
            p.row(card, "Hardest braking", value = "%.2f g".format(s.brake)),
            p.row(card, "Hardest acceleration", value = "%.2f g".format(s.accel)),
            p.row(card, "Hardest cornering", value = "%.2f g".format(s.side)),
            p.row(card, "Sloshing", value = SettingsActivity.duration(s.sloshing)),
            p.row(card, "Spills", value = if (s.spills == 0) "none" else "${s.spills} · ${SettingsActivity.mlText(s.ml)} lost"),
            p.row(card, "Water in the cup", value = "$fillMl ml"),
        )
        if (!finished) p.footer("This drive didn't finish: Mizu was stopped or closed before it ended. Everything up to then is here.")
        else p.footer("g is the force the cup felt, as a share of gravity: 0.3 g is firm braking, 0.5 g is hard.")
        return rows
    }

    private fun actions(fixed: String?, name: String, delete: Long?) {
        val p = page
        val text = { fixed ?: fullText() }
        val items = mutableListOf(
            Triple("Share", p.accent) { share(text(), name) },
            Triple("Save file", p.accent) { save(text(), name) },
        )
        if (delete != null) items.add(Triple("Delete", p.red) { confirmDelete(delete) })
        p.buttons(*items.toTypedArray())
    }

    private fun logSection(log: String) {
        val card = page.section("Log")
        logView = page.mono(card).also { it.text = shown(log) }
    }

    /** Long logs: the page shows the last 2000 lines; Share and Save have all of them. */
    private fun shown(log: String): String {
        val lines = log.trimEnd().lines()
        if (lines.size <= 2000) return log.trimEnd().ifEmpty { "Nothing logged yet." }
        return "… ${lines.size - 2000} earlier lines: Share or Save has them all\n\n" + lines.takeLast(2000).joinToString("\n")
    }

    private fun refreshLive() {
        if (inProgress) {
            val c = Engine.recorder.current
            if (c == null) { finish(); return }
            val s = synchronized(Engine.lock) {
                listOf("%.1f km".format(c.s.km), SettingsActivity.duration(c.s.seconds), "%.2f g".format(c.s.brake), "%.2f g".format(c.s.accel),
                    "%.2f g".format(c.s.side), SettingsActivity.duration(c.s.sloshing),
                    if (c.s.spills == 0) "none" else "${c.s.spills} · ${SettingsActivity.mlText(c.s.ml)} lost")
            }
            for ((i, v) in s.withIndex()) statsRows.getOrNull(i + 1)?.set(value = v)
            val n = c.lines.size
            if (n != shownLines) { shownLines = n; logView?.text = shown(Engine.recorder.currentLog()) }
        } else {
            for ((i, kv) in Engine.stats().withIndex()) statsRows.getOrNull(i)?.set(value = kv.second)
            val entries = Engine.diag.entries()
            if (entries.size != shownLines || entries.size >= 300) {
                shownLines = entries.size
                logView?.text = shown(liveLog())
            }
        }
    }

    private fun liveLog() = buildString {
        for (e in Engine.diag.entries()) append(String.format(Locale.US, "%8.2f  %-5s %s\n", e.t, e.kind.name.lowercase(), e.msg))
    }

    private fun fullText(): String = when {
        live -> Engine.diag.text(Engine.stats())
        inProgress -> Engine.recorder.current?.let { header(it.id) + synchronized(Engine.lock) { "${it.s} (so far)" } + "\n\n" }.orEmpty() +
            Engine.recorder.currentLog()
        else -> ""
    }

    private fun header(start: Long): String {
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        val day = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.US).format(Date(start))
        return "Mizu Native $v · drive of $day\n"
    }

    // ------------------------------------------------------------------ share, save, delete

    private fun share(text: String, name: String) {
        // Big logs go as a file (a text extra over ~500 KB can fail); small ones as text
        if (text.length > 400_000) {
            val uri = write(text, name) ?: return
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share drive log"))
        } else {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, name.removeSuffix(".txt")).putExtra(Intent.EXTRA_TEXT, text), "Share drive log"))
        }
    }

    private fun save(text: String, name: String) {
        if (write(text, name) != null) Toast.makeText(this, "Saved to Downloads/Mizu/$name", Toast.LENGTH_LONG).show()
    }

    /** Write to Downloads/Mizu through MediaStore: no storage permission needed. */
    private fun write(text: String, name: String): Uri? = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Mizu")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        uri
    }.getOrElse {
        Toast.makeText(this, "Couldn't save the file: ${it.message}", Toast.LENGTH_LONG).show()
        null
    }

    private fun confirmDelete(id: Long) {
        AlertDialog.Builder(this)
            .setTitle("Delete this drive?")
            .setMessage("Its summary and log are removed from this phone. This can't be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                Engine.recorder.delete(id)
                Engine.diag.log("Deleted the drive of ${SettingsActivity.whenText(id)}")
                finish()
            }
            .show()
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_LIVE = "live"
        const val EXTRA_CURRENT = "current"

        private fun stamp(t: Long) = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(t))
        fun fileName(start: Long) = "mizu-drive-${stamp(start)}.txt"
    }
}
