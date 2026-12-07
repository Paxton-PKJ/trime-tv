// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import com.osfans.trime.ime.tv.focus.TvLetterLayout
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.TextPaint
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect
import android.widget.EditText
import com.osfans.trime.ime.tv.ui.TvCandidateView
import org.junit.Assert.*
import org.junit.Test

/** Device tests: run only in the authorized Task 6 snapshot/restore scenario. */
@Suppress("DEPRECATION")
class TvSetupNavigationTest {
    private val instrumentation get() = TvSetupTestRunner.current
    // Instrumentation.runOnMainSync does not propagate a Runnable's exception to
    // the test thread; capture it so JUnit can report the complete assertion stack.
    private fun runMain(action: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { action() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    private fun awaitCondition(message: String, timeout: Long = 15000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        capture("failure-" + message.hashCode().toUInt().toString())
        val directory = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "m4-navigation")
        java.io.File(directory, "failure-windows.txt").writeText(instrumentation.uiAutomation.windows.joinToString("\n") { "type=${it.type} focused=${it.isFocused} active=${it.isActive} title=${it.title}" })
        fail(message)
    }
    private fun onMain(condition: () -> Boolean): Boolean {
        var result = false
        runMain { result = condition() }
        return result
    }
    private fun key(code: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            assertTrue("UiAutomation must inject key $code/$action", instrumentation.uiAutomation.injectInputEvent(KeyEvent(now, SystemClock.uptimeMillis(), action, code, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD), true))
        }
        instrumentation.waitForIdleSync()
    }
    private fun window(title: String, present: Boolean) = awaitCondition("Window '$title' present=$present") {
        // Some API 29 TV builds expose null AccessibilityWindowInfo.title even
        // for AlertDialog. Assert the focused window's exact title node instead.
        instrumentation.uiAutomation.windows.any { it.isFocused && it.root?.findAccessibilityNodeInfosByText(title)?.any { node -> node.text?.toString() == title } == true } == present
    }
    private fun ready(activity: TvPageActivity, id: Int) = awaitCondition("Activity window and view $id ready", if (id == TvPageActivity.TEST_EDITOR) 120000 else 15000) {
        onMain { activity.hasWindowFocus() && activity.findViewById<android.view.View>(id)?.isShown == true }
    }
    private fun focus(activity: TvPageActivity, id: Int) {
        ready(activity, id)
        instrumentation.setInTouchMode(false)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        runMain {
            val view = activity.findViewById<android.view.View>(id)
            assertTrue("Trigger $id accepts DPAD focus: focusable=${view.isFocusable} touch=${view.isInTouchMode} enabled=${view.isEnabled} visibility=${view.visibility} attached=${view.isAttachedToWindow}", view.requestFocus())
        }
        awaitCondition("Trigger $id focused") { onMain { activity.currentFocus?.id == id && activity.hasWindowFocus() } }
    }
    private fun imeVisible(visible: Boolean) = awaitCondition("IME visible=$visible") {
        instrumentation.uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == visible
    }
    private fun capture(name: String) {
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        assertNotNull("Screenshot $name", screenshot)
        val directory = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "m4-navigation").apply { mkdirs() }
        java.io.File(directory, "$name.png").outputStream().use { assertTrue(screenshot!!.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        screenshot!!.recycle()
    }
    @Test
    fun testDpadSettingsDialogsRestoreTriggerFocus() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, TvSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as TvSettingsActivity
        try {
            focus(activity, 0x4d411)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            window("键盘高度", true)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            key(KeyEvent.KEYCODE_BACK)
            window("键盘高度", false)
            awaitCondition("Height trigger focus restored") { onMain { activity.hasWindowFocus() && activity.currentFocus?.id == 0x4d411 } }
            focus(activity, TvPageActivity.DIAGNOSTICS)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            window(context.getString(com.osfans.trime.R.string.tv_diagnostics_title), true)
            key(KeyEvent.KEYCODE_BACK)
            awaitCondition("Diagnostics trigger focus restored") { onMain { activity.hasWindowFocus() && activity.currentFocus?.id == TvPageActivity.DIAGNOSTICS } }
        } finally { runMain { activity.finish() } }
    }

    @Test fun testReadySetupUsesStandardEditorAndDpadReturn() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, TvSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as TvSetupActivity
        try {
            ready(activity, TvPageActivity.TEST_EDITOR)
            runMain {
                val editor = activity.findViewById<EditText>(TvPageActivity.TEST_EDITOR)
                assertNotNull("Task 6 prerequisite: prepare, enable, and select the IME first", editor)
                assertEquals(EditText::class.java, editor.javaClass)
                editor.requestFocus()
            }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            imeVisible(true)
            key(KeyEvent.KEYCODE_BACK)
            imeVisible(false)
            focus(activity, TvPageActivity.SETTINGS)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            awaitCondition("Settings activity opened by DPAD") { instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("键盘高度")?.isNotEmpty() == true }
            key(KeyEvent.KEYCODE_BACK)
            ready(activity, TvPageActivity.SETTINGS)
            awaitCondition("Setup settings trigger focus restored") { onMain { activity.currentFocus?.id == TvPageActivity.SETTINGS } }
        } finally { runMain { activity.finish() } }
    }

    @Test fun testCandidateMetricsRespectRealFontScaleAndBold() {
        val base = instrumentation.targetContext
        for (scale in listOf(1f, 1.3f)) for (font in TvFontPreset.entries) {
            val context = base.createConfigurationContext(Configuration(base.resources.configuration).apply { fontScale = scale })
            runMain {
                val view = TvCandidateView(context) {}.apply { candidateTextSizeSp = font.candidateSp.toFloat(); refreshTextMetrics() }
                val paint = TextPaint().apply { textSize = font.candidateSp * context.resources.displayMetrics.scaledDensity }
                val text = "候选文字 WWW"
                val normal = paint.measureText(text)
                paint.typeface = Typeface.DEFAULT_BOLD
                val expected = kotlin.math.ceil(maxOf(normal, paint.measureText(text)).toDouble()).toInt()
                assertEquals(expected, view.measureCandidate(text))
            }
        }
    }

    @Test fun testAllHeightsAndFontsKeepLetterRowsInsideIme() {
        val context = instrumentation.targetContext
        val preferences = PersistentTvPreferences.get(context)
        val original = preferences.settings.value
        runMain { preferences.update(TvSettings()) }
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val activity = instrumentation.startActivitySync(Intent(context, TvSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as TvSetupActivity
        try {
            ready(activity, TvPageActivity.TEST_EDITOR)
            for (layout in TvLetterLayout.entries) for (height in listOf(35, 40, 45)) for (font in TvFontPreset.entries) {
                runMain {
                    preferences.update(TvSettings(heightPercent = height, font = font, layout = layout))
                    val editor = activity.findViewById<EditText>(TvPageActivity.TEST_EDITOR)
                    assertNotNull("Task 6 prerequisite: verified ready/enabled/default IME", editor)
                    editor.requestFocus()
                    (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                        .showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
                imeVisible(true)
                SystemClock.sleep(750)
                val root = automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root
                assertNotNull("IME window must be visible for $height/$font", root)
                val letters = mutableListOf<AccessibilityNodeInfo>()
                val numbers = mutableListOf<AccessibilityNodeInfo>()
                val flanks = mutableListOf<AccessibilityNodeInfo>()
                val expectedFlanks = setOf(
                    "tv:phone", "tv:language", "tv:symbols", "tv:settings",
                    "tv:backspace", "tv:space", "tv:cursor_left", "tv:cursor_right", "tv:editor",
                )
                fun visit(node: AccessibilityNodeInfo) {
                    val desc = node.contentDescription?.toString()
                    when {
                        desc?.matches(Regex("tv:[a-z]")) == true -> letters.add(node)
                        desc?.matches(Regex("tv:[0-9]")) == true -> numbers.add(node)
                        desc in expectedFlanks -> flanks.add(node)
                    }
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                }
                visit(root!!)
                assertEquals("All alphabet cells must remain visible for $height/$font", 26, letters.size)
                assertEquals("All number cells must remain visible for $height/$font", 10, numbers.size)
                assertEquals("All flank cells must remain visible for $height/$font", expectedFlanks, flanks.mapNotNull { it.contentDescription?.toString() }.toSet())
                val flankById = flanks.associateBy { it.contentDescription?.toString() }
                assertEquals("中文", flankById["tv:language"]?.text?.toString())
                val backspaceBounds = Rect().also { flankById["tv:backspace"]!!.getBoundsInScreen(it) }
                val cursorLeftBounds = Rect().also { flankById["tv:cursor_left"]!!.getBoundsInScreen(it) }
                val spaceBounds = Rect().also { flankById["tv:space"]!!.getBoundsInScreen(it) }
                val editorBounds = Rect().also { flankById["tv:editor"]!!.getBoundsInScreen(it) }
                assertTrue("cursor pair must sit directly below backspace", backspaceBounds.bottom <= cursorLeftBounds.top)
                assertTrue("space must sit below cursor pair", cursorLeftBounds.bottom <= spaceBounds.top)
                assertTrue("editor must sit below space", spaceBounds.bottom <= editorBounds.top)
                val window = Rect().also(root::getBoundsInScreen)
                val paint = TextPaint().apply { textSize = font.keySp * context.resources.displayMetrics.scaledDensity }
                val minimumTextHeight = kotlin.math.ceil((paint.descent() - paint.ascent()).toDouble()).toInt()
                (letters + numbers + flanks).forEach { cell ->
                    val bounds = Rect().also(cell::getBoundsInScreen)
                    assertTrue("$height/$font: ${cell.contentDescription} must fit text", bounds.height() >= minimumTextHeight)
                    assertTrue("$height/$font: ${cell.contentDescription} must fit the IME window", window.contains(bounds))
                }
                capture("height-$height-${font.name}-${layout.name}")
                key(KeyEvent.KEYCODE_BACK)
                imeVisible(false)
            }
        } finally {
            runMain { preferences.update(original); activity.finish() }
        }
    }
}
