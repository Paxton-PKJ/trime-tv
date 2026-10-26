// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

data class TvKey(val id: String, val label: String, val text: String? = null)

/** Stable IDs are shared by navigation, rendering and the DPAD acceptance driver. */
object TvKeyboardLayout {
    val letters = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { row ->
        row.map { TvKey(it.toString(), it.toString(), it.toString()) }
    }
    val symbols = listOf("1234567890", "@#￥%&*-+=", "，。？！.,?!").map { row ->
        row.map { TvKey("symbol:$it", it.toString(), it.toString()) }
    }
    fun actions(phoneAllowed: Boolean) = listOfNotNull(
        TvKey("language", "中 / 英"),
        TvKey("symbols", "123 / 符号"),
        TvKey("backspace", "退格"),
        TvKey("space", "空格"),
        TvKey("editor", "完成"),
        TvKey("cursor", "移动光标"),
        if (phoneAllowed) TvKey("phone", "手机输入") else null,
        TvKey("settings", "设置"),
    )
}
