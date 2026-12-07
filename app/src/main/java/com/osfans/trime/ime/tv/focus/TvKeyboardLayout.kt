// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

data class TvKey(val id: String, val label: String, val text: String? = null, val width: Float = 1f)

/** Letter arrangement; both use the same key IDs, so focus survives a switch. */
enum class TvLetterLayout { Qwerty, Alphabet }

/** Stable IDs are shared by navigation, rendering and the DPAD acceptance driver. */
object TvKeyboardLayout {
    private fun keys(rows: List<String>) = rows.map { row -> row.map { TvKey(it.toString(), it.toString(), it.toString()) } }
    private val numberRow = "1234567890".map { TvKey(it.toString(), it.toString(), it.toString()) }
    val qwerty = keys(listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm"))
    /** a–z in reading order, as on most TV keyboards; same row count and height as QWERTY. */
    val alphabet = keys(listOf("1234567890", "abcdefghi", "jklmnopqr", "stuvwxyz"))
    fun letters(
        layout: TvLetterLayout,
        capsEnabled: Boolean = false,
        capsActive: Boolean = false,
    ): List<List<TvKey>> {
        val base = if (layout == TvLetterLayout.Alphabet) alphabet else qwerty
        return base.mapIndexed { rowIndex, row ->
            val mapped = if (rowIndex > 0 && capsEnabled && capsActive) {
                row.map { it.copy(label = it.label.uppercase()) }
            } else {
                row
            }
            if (capsEnabled && rowIndex == base.lastIndex) {
                val capsWidth = (10f - row.sumOf { it.width.toDouble() }.toFloat()) / 2f
                listOf(TvKey("caps", if (capsActive) "大写" else "小写", width = capsWidth)) + mapped
            } else {
                mapped
            }
        }
    }
    val symbols = listOf(numberRow) + listOf("@#￥%&*-+=", "，。？！.,?!", "、：；“”（）/\\_").map { row ->
        row.map { TvKey("symbol:$it", it.toString(), it.toString()) }
    }
    fun leftFlank(phoneAllowed: Boolean): List<List<TvKey>> = listOfNotNull(
        if (phoneAllowed) listOf(TvKey("phone", "扫码输入")) else null,
        listOf(TvKey("language", "中文")),
        listOf(TvKey("symbols", "符号")),
        listOf(TvKey("settings", "设置")),
    )
    val rightFlank: List<List<TvKey>> = listOf(
        listOf(TvKey("backspace", "退格")),
        listOf(TvKey("cursor_left", "◀"), TvKey("cursor_right", "▶")),
        listOf(TvKey("space", "空格")),
        listOf(TvKey("editor", "完成")),
    )
    fun actions(phoneAllowed: Boolean) = leftFlank(phoneAllowed).flatten() + rightFlank.flatten()
}
