// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv

import android.os.Build
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors

/**
 * Measures the user-visible requirement: once the TV keyboard appears, the dictionary must be
 * usable within 2 s, for the first showing in a process (cold) and later showings (warm).
 * The keyboard appears with its first drawn frame; the window surface stays hidden until then.
 * Records go to Timber and a small file, since logcat is unavailable on some TVs.
 */
object TvStartupTrace {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "tv-startup-trace").apply { isDaemon = true } }
    private var file: File? = null
    private var shownAt = 0L
    private var drawnAt = 0L
    private var shownInProcess = 0
    private val records = mutableListOf<JSONObject>()
    private val steps = JSONObject()

    /** Most recent records, newest last (for diagnostics and instrumentation). */
    @Synchronized fun recent(): List<JSONObject> = records.toList()

    @Synchronized fun init(directory: File) { file = File(directory, "tv-startup-trace.jsonl") }

    /** Setup step durations since the last record, attached to the next one. */
    @Synchronized fun step(name: String, millis: Long) { steps.put(name, millis) }

    @Synchronized fun keyboardShown(usable: Boolean) {
        shownAt = SystemClock.elapsedRealtime()
        drawnAt = 0L
        shownInProcess++
        if (usable) dictionaryUsable()
    }

    /** First frame of the keyboard drawn after a showing. */
    @Synchronized fun keyboardDrawn() { if (shownAt != 0L && drawnAt == 0L) drawnAt = SystemClock.elapsedRealtime() }

    @Synchronized fun keyboardHidden() { shownAt = 0L }

    /** Call when the session is established on a Ready engine; only the first per showing counts. */
    @Synchronized fun dictionaryUsable() {
        if (shownAt == 0L) return
        val now = SystemClock.elapsedRealtime()
        val record = JSONObject().put("kind", if (shownInProcess == 1) "cold" else "warm")
            .put("showing", shownInProcess).put("keyboardToUsableMs", now - shownAt)
            // Usable before the first frame means usable when the keyboard appears.
            .put("drawnToUsableMs", if (drawnAt == 0L) 0L else now - drawnAt)
            .put("shownToDrawnMs", if (drawnAt == 0L) JSONObject.NULL else drawnAt - shownAt)
            .put("atElapsedMs", now)
        if (Build.VERSION.SDK_INT >= 24) record.put("processStartToUsableMs", now - Process.getStartElapsedRealtime())
            .put("processStartToShownMs", shownAt - Process.getStartElapsedRealtime())
        if (steps.length() > 0) record.put("steps", JSONObject(steps.toString()))
        steps.keys().asSequence().toList().forEach(steps::remove)
        shownAt = 0L
        records += record
        if (records.size > 50) records.removeAt(0)
        Timber.i("TV keyboard usable: %s", record)
        val target = file ?: return
        val line = record.toString() + "\n"
        io.execute {
            runCatching {
                target.appendText(line)
                if (target.length() > 64 * 1024) target.writeText(target.readLines().takeLast(50).joinToString("\n", postfix = "\n"))
            }
        }
    }
}
