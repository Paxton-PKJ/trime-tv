// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.session

import android.os.Build
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** Providers are evaluated on the IME thread for every operation; no captured connection. */
class InputConnectionSink(
    private val connection: () -> InputConnection?,
    private val editor: () -> EditorInfo?,
    private val visible: () -> Boolean,
) : EditorSink {
    override fun isActive() = visible() && EditorPolicy.allowsRemote(editor()) && connection() != null

    override fun insert(text: String): Boolean {
        if (!isActive()) return false
        return connection()?.commitText(text, 1) == true
    }

    override fun backspace(): Boolean {
        if (!isActive()) return false
        val ic = connection() ?: return false
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) return ic.commitText("", 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return ic.deleteSurroundingTextInCodePoints(1, 0)
        }
        val before = ic.getTextBeforeCursor(2, 0) ?: return false
        if (before.isEmpty()) return true
        val units = UnicodeText.previousCodePointUnits(before)
        return units != 0 && ic.deleteSurroundingText(units, 0)
    }

    override fun editorAction(): Boolean {
        if (!isActive()) return false
        val info = editor() ?: return false
        val action = EditorPolicy.action(info) ?: return false
        return connection()?.performEditorAction(action) == true
    }
}
