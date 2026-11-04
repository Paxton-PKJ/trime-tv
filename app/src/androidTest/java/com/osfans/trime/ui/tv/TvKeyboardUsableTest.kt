// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.os.SystemClock
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.TvStartupTrace
import com.osfans.trime.ime.tv.ui.TvInputView
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * User-visible requirement: once the TV keyboard appears, typing must produce candidates
 * within 2 s, for a cold first showing and for warm showings. Keys are pressed on the real
 * keyboard; presses before Ready are swallowed by the product gate, so typing is retried.
 * Isolated package only; nothing is committed, so the user dictionary learns nothing.
 */
class TvKeyboardUsableTest {
    @Test fun testKeyboardUsableWithinTwoSeconds() = runBlocking {
        val instrumentation = TvSetupTestRunner.current
        val context = instrumentation.targetContext
        require(context.packageName == PACKAGE)
        val output = File(context.getExternalFilesDir(null), "m4-fresh").apply { mkdirs() }
        val imeId = "$PACKAGE/com.osfans.trime.ime.core.TrimeInputMethodService"
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
        val activeField = TrimeInputMethodService::class.java.getDeclaredField("activeTvService").apply { isAccessible = true }
        val viewField = TrimeInputMethodService::class.java.getDeclaredField("tvInputView").apply { isAccessible = true }
        fun active(): TrimeInputMethodService? = (activeField.get(null) as java.lang.ref.WeakReference<*>).get() as? TrimeInputMethodService
        fun mainView(): Pair<TrimeInputMethodService, TvInputView>? {
            var found: Pair<TrimeInputMethodService, TvInputView>? = null
            instrumentation.runOnMainSync {
                val service = active()
                val view = service?.let { viewField.get(it) as? TvInputView }
                if (service != null && view != null && view.isShown && view.isAttachedToWindow && service.isInputViewShown) found = service to view
            }
            return found
        }
        fun descendants(view: android.view.View): List<android.view.View> = listOf(view) +
            if (view is android.view.ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

        suspend fun measure(label: String, trigger: () -> Unit): JSONObject {
            val record = JSONObject().put("scenario", label)
            trigger()
            var shown: Pair<TrimeInputMethodService, TvInputView>? = null
            val showDeadline = SystemClock.elapsedRealtime() + 30000
            while (shown == null && SystemClock.elapsedRealtime() < showDeadline) { shown = mainView(); if (shown == null) delay(20) }
            requireNotNull(shown) { "$label: keyboard never shown" }
            val shownAt = SystemClock.elapsedRealtime()
            val (service, view) = shown
            record.put("serviceIdentity", System.identityHashCode(service))
            val attempts = JSONArray()
            var usableAt = -1L
            val deadline = shownAt + 15000
            while (usableAt < 0 && SystemClock.elapsedRealtime() < deadline) {
                // Letters pressed before Ready are swallowed by the product gate.
                while (!service.tvRimeReady && SystemClock.elapsedRealtime() < deadline) delay(10)
                val attempt = JSONObject().put("readyAfterShownMs", SystemClock.elapsedRealtime() - shownAt)
                val keys = JSONArray()
                var firstAt = -1L
                var texts = emptyList<String>()
                // One key at a time, as with a remote; each click clears the line synchronously,
                // so the next non-empty line belongs to this key.
                for (c in "nihao") {
                    val pressedAt = SystemClock.elapsedRealtime()
                    instrumentation.runOnMainSync { descendants(view).single { it.contentDescription == "tv:$c" }.performClick() }
                    texts = emptyList()
                    // An editor restart after the press clears the composition; the key is gone, not slow.
                    val revisionAtPress = service.tvEditorRevision
                    var restarted = false
                    while (texts.isEmpty() && !restarted && SystemClock.elapsedRealtime() < pressedAt + 3000) {
                        texts = view.candidateController.state.value.line?.cells?.map { it.candidate.text }.orEmpty()
                        restarted = texts.isEmpty() && service.tvEditorRevision != revisionAtPress
                        if (texts.isEmpty()) delay(5)
                    }
                    val at = SystemClock.elapsedRealtime()
                    keys.put(JSONObject().put("key", c.toString()).put("candidatesMs", if (texts.isEmpty()) JSONObject.NULL else at - pressedAt)
                        .put("candidates", JSONArray(texts.take(3))).put("editorRestarted", restarted))
                    if (texts.isEmpty()) break
                    if (firstAt < 0) firstAt = at
                    delay(150)
                }
                val ok = "你好" in texts.take(3) && keys.length() == 5
                attempt.put("keys", keys).put("nihao", ok)
                // Engine state and clearing go through the same ordered queue; nothing is committed.
                var job: kotlinx.coroutines.Job? = null
                instrumentation.runOnMainSync {
                    job = service.postTvRimeJob { attempt.put("rawInput", getRawInput()); clearComposition() }
                }
                job?.join()
                attempts.put(attempt)
                if (ok) usableAt = firstAt else delay(50)
            }
            record.put("attempts", attempts).put("shownToCandidatesMs", if (usableAt < 0) JSONObject.NULL else usableAt - shownAt)
                .put("trace", TvStartupTrace.recent().lastOrNull() ?: JSONObject.NULL)
            return record
        }

        val probe = "io.github.paxtonpkj.trime.tv.probe/.MainActivity"
        val results = JSONArray()
        try {
            results.put(measure("cold-first-showing") {
                shell("ime enable $imeId"); shell("ime set $imeId")
                shell("settings put secure show_ime_with_hard_keyboard 1")
                shell("am start -n $probe")
            })
            results.put(measure("warm-reshow") {
                shell("am force-stop io.github.paxtonpkj.trime.tv.probe"); shell("input keyevent HOME")
                SystemClock.sleep(1500)
                shell("am start -n $probe")
            })
            val before = active()
            results.put(measure("warm-service-recreated") {
                shell("am force-stop io.github.paxtonpkj.trime.tv.probe"); shell("input keyevent HOME")
                shell("ime set com.skyworth.tianciime/.service.TianciImms")
                val until = SystemClock.elapsedRealtime() + 10000
                while (active() === before && before != null && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
                shell("ime set $imeId")
                shell("am start -n $probe")
            }.put("previousServiceDestroyed", active() !== before))
        } finally {
            val index = (output.listFiles()?.count { it.name.startsWith("keyboard-usable-") } ?: 0) + 1
            File(output, "keyboard-usable-$index.json").writeText(results.toString(2))
        }
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i)
            val ms = r.opt("shownToCandidatesMs")
            assertTrue("${r.getString("scenario")}: keyboard to usable dictionary $ms ms, limit 2000 ms", ms is Number && ms.toLong() <= 2000)
            val attempts = r.getJSONArray("attempts")
            val keys = attempts.getJSONObject(attempts.length() - 1).getJSONArray("keys")
            val slowest = (0 until keys.length()).maxOf { keys.getJSONObject(it).getLong("candidatesMs") }
            assertTrue("${r.getString("scenario")}: slowest key to candidates $slowest ms, limit 2000 ms", slowest <= 2000)
        }
    }

    companion object { private const val PACKAGE = "io.github.paxtonpkj.trime.tv.m4fresh.debug" }
}
