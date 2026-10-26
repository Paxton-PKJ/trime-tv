// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import kotlin.math.abs

enum class TvZone { KEYS, CANDIDATES, ACTIONS }
enum class TvDirection { LEFT, RIGHT, UP, DOWN }
data class TvFocus(val zone: TvZone, val itemId: String)

/** Pure navigation graph. Candidate down restores the key that entered the strip. */
class TvFocusModel {
    var rows = TvKeyboardLayout.letters
        private set
    var actions = TvKeyboardLayout.actions(true)
        private set
    var candidates = emptyList<String>()
        private set
    var focus = TvFocus(TvZone.KEYS, "q")
        private set
    private var lastKey = focus

    fun configure(symbols: Boolean, phoneAllowed: Boolean) {
        rows = if (symbols) TvKeyboardLayout.symbols else TvKeyboardLayout.letters
        actions = TvKeyboardLayout.actions(phoneAllowed)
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

    fun updateCandidates(count: Int, previous: Boolean, next: Boolean, pageChanged: Boolean = false) {
        candidates = if (count == 0) emptyList() else buildList {
            if (previous) add("previous")
            repeat(count) { add("candidate:$it") }
            if (next) add("next")
        }
        if (pageChanged && count > 0) focus = TvFocus(TvZone.CANDIDATES, "candidate:0")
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
                    select(TvFocus(TvZone.KEYS, nearest(rows.last(), center(index, actions.size))))
                } else {
                    // A second route to the top prevents a long return trip from the function bar.
                    select(TvFocus(TvZone.KEYS, nearest(rows.first(), center(index, actions.size))))
                }
            }
            TvZone.KEYS -> {
                val row = rows.indexOfFirst { keys -> keys.any { it.id == focus.itemId } }
                val col = rows[row].indexOfFirst { it.id == focus.itemId }
                when {
                    horizontal -> select(focus.copy(itemId = rows[row][(col + delta).coerceIn(rows[row].indices)].id))
                    row + delta in rows.indices -> select(focus.copy(itemId = nearest(rows[row + delta], center(col, rows[row].size))))
                    direction == TvDirection.UP && candidates.isNotEmpty() -> focus = TvFocus(TvZone.CANDIDATES, "candidate:0")
                    else -> focus = TvFocus(TvZone.ACTIONS, nearest(actions, center(col, rows[row].size)))
                }
            }
        }
        return focus
    }

    private fun center(index: Int, count: Int) = (index + 0.5) / count
    private fun nearest(keys: List<TvKey>, x: Double) = keys.indices.minBy { abs(center(it, keys.size) - x) }.let { keys[it].id }
}
