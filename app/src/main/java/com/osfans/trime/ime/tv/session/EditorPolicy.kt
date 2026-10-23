// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.session

import android.text.InputType
import android.view.inputmethod.EditorInfo

object EditorPolicy {
    fun allowsRemote(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_NULL) return false
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation !in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )
            InputType.TYPE_CLASS_NUMBER -> variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> true
        }
    }

    fun action(info: EditorInfo): Int? {
        if (!allowsRemote(info) || info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
            info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        ) return null
        if (!info.actionLabel.isNullOrEmpty() && info.actionId != 0) return info.actionId
        return (info.imeOptions and EditorInfo.IME_MASK_ACTION).takeIf {
            it in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS
        }
    }
}
