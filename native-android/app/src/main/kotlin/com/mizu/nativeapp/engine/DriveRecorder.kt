package com.mizu.nativeapp.engine

import com.mizu.nativeapp.sensors.DriveSummary
import com.mizu.nativeapp.ui.Diag
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** One saved drive: its summary. The log is a separate file, read only when opened. */
class SavedDrive(
    val id: Long,
    val start: Long,
    val end: Long,
    val finished: Boolean,
    val fillMl: Int,
    val s: DriveSummary,
)

/**
 * Keeps each drive on disk with its own log, so nothing depends on the app
 * staying open or on a USB cable. A drive's log starts a minute before the
 * drive (to catch the mount measurement and setup) and ends with its summary.
 *
 * Files, in the app's private storage: `drives/<id>.json` (summary, small,
 * read for the history list) and `drives/<id>.log` (the log, read when a
 * drive is opened). A drive in progress is saved every 30 s, so a crash or a
 * killed app loses at most that much; it then shows as unfinished.
 */
class DriveRecorder(root: File) {
    class Line(val wall: Long, val kind: Diag.Kind, val msg: String)
    class Current(val id: Long, val fillMl: Int, val s: DriveSummary) {
        val lines = ArrayList<Line>()
    }

    private val dir = File(root, "drives").apply { mkdirs() }
    private val io = Executors.newSingleThreadExecutor()
    private val preRoll = ArrayDeque<Line>()
    var current: Current? = null
        private set
    private var lastSave = 0L

    @Synchronized fun line(kind: Diag.Kind, msg: String) {
        val l = Line(System.currentTimeMillis(), kind, msg)
        val c = current
        if (c != null) {
            if (c.lines.size < 20_000) c.lines.add(l)
            return
        }
        preRoll.addLast(l)
        while (preRoll.isNotEmpty() && (l.wall - preRoll.first().wall > 60_000 || preRoll.size > 400)) preRoll.removeFirst()
    }

    @Synchronized fun begin(s: DriveSummary, fillMl: Int) {
        val c = Current(System.currentTimeMillis(), fillMl, s)
        c.lines.addAll(preRoll)
        preRoll.clear()
        current = c
        lastSave = c.id
    }

    /** Call often; saves the drive in progress every 30 s. */
    @Synchronized fun tick() {
        val c = current ?: return
        val now = System.currentTimeMillis()
        if (now - lastSave < 30_000) return
        lastSave = now
        save(c, finished = false)
    }

    @Synchronized fun saveNow() {
        current?.let { save(it, finished = false) }
    }

    @Synchronized fun finish() {
        val c = current ?: return
        save(c, finished = true)
        current = null
    }

    /** Snapshot under the lock, write on the IO thread. */
    private fun save(c: Current, finished: Boolean) {
        val end = System.currentTimeMillis()
        val s = c.s
        val json = JSONObject()
            .put("id", c.id).put("start", c.id).put("end", end).put("finished", finished).put("fillMl", c.fillMl)
            .put("seconds", s.seconds).put("km", s.km).put("brake", s.brake).put("accel", s.accel).put("side", s.side)
            .put("sloshing", s.sloshing).put("spills", s.spills).put("ml", s.ml)
            .toString()
        val log = buildString { for (l in c.lines) append(lineText(l)).append('\n') }
        io.execute {
            write(File(dir, "${c.id}.log"), log)
            write(File(dir, "${c.id}.json"), json)
            prune()
        }
    }

    private fun write(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Keep the newest 200 drives. */
    private fun prune() {
        val all = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name } ?: return
        for (f in all.drop(200)) {
            f.delete()
            File(f.path.removeSuffix(".json") + ".log").delete()
        }
    }

    /** Saved drives, newest first. */
    fun list(): List<SavedDrive> {
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val j = JSONObject(f.readText())
                val s = DriveSummary().apply {
                    seconds = j.getDouble("seconds"); km = j.getDouble("km")
                    brake = j.getDouble("brake"); accel = j.getDouble("accel"); side = j.getDouble("side")
                    sloshing = j.getDouble("sloshing"); spills = j.getInt("spills"); ml = j.getDouble("ml")
                }
                SavedDrive(j.getLong("id"), j.getLong("start"), j.getLong("end"), j.getBoolean("finished"), j.optInt("fillMl", 250), s)
            }.getOrNull()
        }.sortedByDescending { it.start }
    }

    fun log(id: Long): String = runCatching { File(dir, "$id.log").readText() }.getOrDefault("")

    @Synchronized fun currentLog(): String = buildString { current?.lines?.forEach { append(lineText(it)).append('\n') } }

    fun delete(id: Long) {
        File(dir, "$id.json").delete()
        File(dir, "$id.log").delete()
    }

    companion object {
        private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        fun lineText(l: Line): String = synchronized(clock) { clock.format(Date(l.wall)) } + "  " + l.kind.name.lowercase().padEnd(5) + "  " + l.msg
    }
}
