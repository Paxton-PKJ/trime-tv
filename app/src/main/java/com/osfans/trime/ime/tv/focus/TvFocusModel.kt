// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import kotlin.math.abs

enum class TvZone { KEYS, CANDIDATES, ACTIONS }
enum class TvDirection { LEFT, RIGHT, UP, DOWN }
data class TvFocus(val zone: TvZone, val itemId: String)

/**
 * Pure navigation graph. Candidate down restores the key that entered the strip.
 * Keys share one width ([columns] per row) and short rows are centred, so vertical moves
 * pick the key that is visually closest, the same way the keyboard is drawn.
 */
class TvFocusModel {
    var rows = TvKeyboardLayout.qwerty
        private set
    val columns get() = rows.maxOf { it.size }
    var actions = TvKeyboardLayout.actions(true)
        private set
    var candidates = emptyList<String>()
        private set
    var focus = TvFocus(TvZone.KEYS, "q")
        private set
    private var lastKey = focus

    fun configure(symbols: Boolean, phoneAllowed: Boolean, layout: TvLetterLayout = TvLetterLayout.Qwerty) {
        rows = if (symbols) TvKeyboardLayout.symbols else TvKeyboardLayout.letters(layout)
        actions = TvKeyboardLayout.actions(phoneAllowed, layoutSwitch = !symbols)
        if (rows.flatten().none { it.id == lastKey.itemId }) lastKey = TvFocus(TvZone.KEYS, rows[0][0].id)
        if (focus !in allFocuses()) focus = lastKey
    }

    fun allFocuses(): List<TvFocus> = rows.flatten().map { TvFocus(TvZone.KEYS, it.id) } +
        candidates.map { TvFocus(TvZone.CANDIDATES, it) } + actions.map { TvFocus(TvZone.ACTIONS, it.id) }

    fun select(target: TvFocus) {
        if (target !in allFocuses()) return
        focus = target
        if (target.zone == TvZone.KEYS) lastKey = target
    }

    fun restoreKey() { focus = lastKey }

    fun updateCandidates(globalIndices: List<Int>, selectedGlobalIndex: Int? = null) {
        candidates = globalIndices.map { "candidate:$it" }
        if (focus.zone == TvZone.CANDIDATES && selectedGlobalIndex != null && "candidate:$selectedGlobalIndex" in candidates) {
            focus = TvFocus(TvZone.CANDIDATES, "candidate:$selectedGlobalIndex")
        }
        if (focus.zone == TvZone.CANDIDATES && focus.itemId !in candidates) restoreKey()
    }

    fun move(direction: TvDirection): TvFocus {
        val horizontal = direction == TvDirection.LEFT || direction == TvDirection.RIGHT
        val delta = if (direction == TvDirection.LEFT || direction == TvDirection.UP) -1 else 1
        when (focus.zone) {
            TvZone.CANDIDATES -> {
                if (horizontal) {
                    focus = focus.copy(itemId = candidates[(candidates.indexOf(focus.itemId) + delta).coerceIn(candidates.indices)])
                } else if (direction == TvDirection.DOWN) restoreKey()
            }
            TvZone.ACTIONS -> {
                val index = actions.indexOfFirst { it.id == focus.itemId }
                if (horizontal) {
                    focus = focus.copy(itemId = actions[(index + delta).coerceIn(actions.indices)].id)
                } else if (direction == TvDirection.UP) {
                    select(TvFocus(TvZone.KEYS, nearestKey(rows.last(), center(index, actions.size))))
                } else {
                    // A second route to the top prevents a long return trip from the function bar.
                    select(TvFocus(TvZone.KEYS, nearestKey(rows.first(), center(index, actions.size))))
                }
            }
            TvZone.KEYS -> {
                val row = rows.indexOfFirst { keys -> keys.any { it.id == focus.itemId } }
                val col = rows[row].indexOfFirst { it.id == focus.itemId }
                when {
                    horizontal -> select(focus.copy(itemId = rows[row][(col + delta).coerceIn(rows[row].indices)].id))
                    row + delta in rows.indices -> select(focus.copy(itemId = nearestKey(rows[row + delta], keyCenter(rows[row], col))))
                    direction == TvDirection.UP && candidates.isNotEmpty() -> focus = TvFocus(TvZone.CANDIDATES, candidates.first())
                    else -> focus = TvFocus(TvZone.ACTIONS, actions[nearest(actions.size, keyCenter(rows[row], col)) { center(it, actions.size) }].id)
                }
            }
        }
        return focus
    }

    private fun center(index: Int, count: Int) = (index + 0.5) / count
    /** Horizontal centre (0..1) of a key in a centred row of equal-width keys. */
    internal fun keyCenter(row: List<TvKey>, index: Int) = ((columns - row.size) / 2.0 + index + 0.5) / columns
    private fun nearest(count: Int, x: Double, centerOf: (Int) -> Double) = (0 until count).minBy { abs(centerOf(it) - x) }
    private fun nearestKey(row: List<TvKey>, x: Double) = row[nearest(row.size, x) { keyCenter(row, it) }].id
}
