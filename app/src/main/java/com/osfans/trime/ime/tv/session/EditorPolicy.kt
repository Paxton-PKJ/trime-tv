// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.session

import android.text.InputType
import android.view.inputmethod.EditorInfo

object EditorPolicy {
    fun isPasswordInputType(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    fun isPassword(info: EditorInfo?): Boolean = info != null && isPasswordInputType(info.inputType)

    fun allowsRemote(info: EditorInfo?): Boolean = info != null

    fun actionFor(inputType: Int, imeOptions: Int, actionLabel: CharSequence?, actionId: Int): Int? {
        if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
            (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
                inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
        ) return null
        if (!actionLabel.isNullOrEmpty() && actionId != 0) return actionId
        return (imeOptions and EditorInfo.IME_MASK_ACTION).takeIf {
            it in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS
        }
    }

    fun action(info: EditorInfo): Int? = actionFor(info.inputType, info.imeOptions, info.actionLabel, info.actionId)
}
