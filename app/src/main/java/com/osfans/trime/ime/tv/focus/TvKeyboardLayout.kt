// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

data class TvKey(val id: String, val label: String, val text: String? = null)

/** Letter arrangement; both use the same key IDs, so focus survives a switch. */
enum class TvLetterLayout { Qwerty, Alphabet }

/** Stable IDs are shared by navigation, rendering and the DPAD acceptance driver. */
object TvKeyboardLayout {
    private fun keys(rows: List<String>) = rows.map { row -> row.map { TvKey(it.toString(), it.toString(), it.toString()) } }
    val qwerty = keys(listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"))
    /** a–z in reading order, as on most TV keyboards; same row count and height as QWERTY. */
    val alphabet = keys(listOf("abcdefghi", "jklmnopqr", "stuvwxyz"))
    fun letters(layout: TvLetterLayout) = if (layout == TvLetterLayout.Alphabet) alphabet else qwerty
    val symbols = listOf("1234567890", "@#￥%&*-+=", "，。？！.,?!").map { row ->
        row.map { TvKey("symbol:$it", it.toString(), it.toString()) }
    }
    fun actions(phoneAllowed: Boolean, layoutSwitch: Boolean = true) = listOfNotNull(
        TvKey("language", "中 / 英"),
        TvKey("symbols", "123/符号"),
        if (layoutSwitch) TvKey("layout", "布局") else null,
        TvKey("backspace", "退格"),
        TvKey("space", "空格"),
        TvKey("editor", "完成"),
        TvKey("cursor", "移动光标"),
        if (phoneAllowed) TvKey("phone", "手机输入") else null,
        TvKey("settings", "设置"),
    )
}
