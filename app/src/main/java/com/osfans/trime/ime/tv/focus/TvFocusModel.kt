// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import kotlin.math.abs
import kotlin.math.roundToInt

enum class TvZone { KEYS, CANDIDATES, ACTIONS }
enum class TvDirection { LEFT, RIGHT, UP, DOWN }
data class TvFocus(val zone: TvZone, val itemId: String)

/**
 * Pure 2D navigation graph. Candidate down restores the key that entered the strip.
 * Keys use [TvKey.width] weights with [columns] per row; rows starting with `"caps"`
 * place it in the left inset slot while shorter letter rows stay centred, so vertical moves
 * pick the key that is visually closest, while row edges enter/wrap across the aligned flanks.
 */
class TvFocusModel {
    var rows = TvKeyboardLayout.qwerty
        private set
    val columns get() = rows.maxOf { row -> row.sumOf { it.width.toDouble() }.roundToInt() }
    var leftFlank = TvKeyboardLayout.leftFlank(true)
        private set
    var rightFlank = TvKeyboardLayout.rightFlank
        private set
    var actions = leftFlank.flatten() + rightFlank.flatten()
        private set
    var candidates = emptyList<String>()
        private set
    var focus = TvFocus(TvZone.KEYS, "q")
        private set
    private var lastKey = focus
    private var verticalAnchorX: Double = centerOfKeyId(focus.itemId) ?: 0.05

    fun configure(
        symbols: Boolean,
        phoneAllowed: Boolean,
        layout: TvLetterLayout = TvLetterLayout.Qwerty,
        capsEnabled: Boolean = false,
        capsActive: Boolean = false,
    ) {
        rows = if (symbols) TvKeyboardLayout.symbols else TvKeyboardLayout.letters(layout, capsEnabled, capsActive)
        leftFlank = TvKeyboardLayout.leftFlank(phoneAllowed)
        rightFlank = TvKeyboardLayout.rightFlank
        actions = leftFlank.flatten() + rightFlank.flatten()
        if (rows.flatten().none { it.id == lastKey.itemId }) {
            lastKey = TvFocus(TvZone.KEYS, if (symbols) rows[0][0].id else rows[1][0].id)
        }
        if (focus !in allFocuses()) focus = lastKey
        val anchorTargetId = if (focus.zone == TvZone.KEYS) focus.itemId else lastKey.itemId
        val anchorRow = rows.firstOrNull { row -> row.any { it.id == anchorTargetId } }
        if (anchorRow != null && nearestKey(anchorRow, verticalAnchorX) != anchorTargetId) {
            centerOfKeyId(anchorTargetId)?.let { verticalAnchorX = it }
        }
    }

    fun allFocuses(): List<TvFocus> = rows.flatten().map { TvFocus(TvZone.KEYS, it.id) } +
        candidates.map { TvFocus(TvZone.CANDIDATES, it) } + actions.map { TvFocus(TvZone.ACTIONS, it.id) }

    fun select(target: TvFocus) {
        if (target !in allFocuses()) return
        focus = target
        if (target.zone == TvZone.KEYS) {
            if (target.itemId != "caps") lastKey = target
            centerOfKeyId(target.itemId)?.let { verticalAnchorX = it }
        }
    }

    private fun selectVertical(target: TvFocus) {
        focus = target
        if (target.zone == TvZone.KEYS && target.itemId != "caps") lastKey = target
    }

    fun restoreKey() {
        focus = lastKey
        val row = rows.firstOrNull { r -> r.any { it.id == focus.itemId } }
        if (row != null && nearestKey(row, verticalAnchorX) != focus.itemId) {
            centerOfKeyId(focus.itemId)?.let { verticalAnchorX = it }
        }
    }

    fun updateCandidates(globalIndices: List<Int>, selectedGlobalIndex: Int? = null) {
        candidates = globalIndices.map { "candidate:$it" }
        if (focus.zone == TvZone.CANDIDATES && selectedGlobalIndex != null && "candidate:$selectedGlobalIndex" in candidates) {
            focus = TvFocus(TvZone.CANDIDATES, "candidate:$selectedGlobalIndex")
        }
        if (focus.zone == TvZone.CANDIDATES && focus.itemId !in candidates) restoreKey()
    }

    fun verticalPreviewKeys(): Set<String> = when (focus.zone) {
        TvZone.KEYS -> rows.mapTo(mutableSetOf()) { row -> nearestKey(row, verticalAnchorX) }
            .apply { remove(focus.itemId) }
        TvZone.CANDIDATES -> setOf(lastKey.itemId)
        TvZone.ACTIONS -> emptySet()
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
            TvZone.ACTIONS -> moveInFlank(direction, horizontal, delta)
            TvZone.KEYS -> {
                val row = rows.indexOfFirst { keys -> keys.any { it.id == focus.itemId } }
                val col = rows[row].indexOfFirst { it.id == focus.itemId }
                when {
                    direction == TvDirection.LEFT && col == 0 -> {
                        val target = leftFlank[nearestRow(leftFlank.size, center(row, rows.size))]
                        focus = TvFocus(TvZone.ACTIONS, target.last().id)
                    }
                    direction == TvDirection.RIGHT && col == rows[row].lastIndex -> {
                        val target = rightFlank[nearestRow(rightFlank.size, center(row, rows.size))]
                        focus = TvFocus(TvZone.ACTIONS, target.first().id)
                    }
                    horizontal -> select(focus.copy(itemId = rows[row][col + delta].id))
                    row + delta in rows.indices -> {
                        val nextId = nearestKey(rows[row + delta], verticalAnchorX)
                        selectVertical(TvFocus(TvZone.KEYS, nextId))
                    }
                    direction == TvDirection.UP && candidates.isNotEmpty() -> focus = TvFocus(TvZone.CANDIDATES, candidates.first())
                }
            }
        }
        return focus
    }

    private fun moveInFlank(direction: TvDirection, horizontal: Boolean, delta: Int) {
        val leftRow = leftFlank.indexOfFirst { row -> row.any { it.id == focus.itemId } }
        val isLeft = leftRow >= 0
        val flank = if (isLeft) leftFlank else rightFlank
        val row = if (isLeft) leftRow else rightFlank.indexOfFirst { r -> r.any { it.id == focus.itemId } }
        val col = flank[row].indexOfFirst { it.id == focus.itemId }
        when {
            horizontal && col + delta in flank[row].indices -> {
                focus = focus.copy(itemId = flank[row][col + delta].id)
            }
            direction == TvDirection.RIGHT && isLeft -> {
                val targetRow = rows[nearestRow(rows.size, center(row, flank.size))]
                select(TvFocus(TvZone.KEYS, targetRow.first().id))
            }
            direction == TvDirection.LEFT && !isLeft -> {
                val targetRow = rows[nearestRow(rows.size, center(row, flank.size))]
                select(TvFocus(TvZone.KEYS, targetRow.last().id))
            }
            direction == TvDirection.LEFT && isLeft -> {
                val target = rightFlank[nearestRow(rightFlank.size, center(row, leftFlank.size))]
                focus = TvFocus(TvZone.ACTIONS, target.last().id)
            }
            direction == TvDirection.RIGHT && !isLeft -> {
                val target = leftFlank[nearestRow(leftFlank.size, center(row, rightFlank.size))]
                focus = TvFocus(TvZone.ACTIONS, target.first().id)
            }
            !horizontal && row + delta in flank.indices -> {
                val targetRow = flank[row + delta]
                val x = center(col, flank[row].size)
                val targetCol = nearest(targetRow.size, x) { center(it, targetRow.size) }
                focus = TvFocus(TvZone.ACTIONS, targetRow[targetCol].id)
            }
            direction == TvDirection.UP && row == 0 && candidates.isNotEmpty() -> {
                focus = TvFocus(TvZone.CANDIDATES, candidates.first())
            }
        }
    }

    private fun centerOfKeyId(id: String): Double? {
        val r = rows.indexOfFirst { row -> row.any { it.id == id } }
        if (r < 0) return null
        val c = rows[r].indexOfFirst { it.id == id }
        return if (c >= 0) keyCenter(rows[r], c) else null
    }

    private fun center(index: Int, count: Int) = (index + 0.5) / count
    private fun nearestRow(count: Int, y: Double) = nearest(count, y) { center(it, count) }
    /** Horizontal centre (0..1) of a key, matching [com.osfans.trime.ime.tv.ui.TvKeyboardView]. */
    internal fun keyCenter(row: List<TvKey>, index: Int): Double {
        val totalWidth = row.sumOf { it.width.toDouble() }
        val leftInset = if (row.firstOrNull()?.id == "caps") 0.0 else (columns - totalWidth) / 2.0
        val offset = row.take(index).sumOf { it.width.toDouble() }
        return (leftInset + offset + row[index].width / 2.0) / columns
    }
    private fun nearest(count: Int, x: Double, centerOf: (Int) -> Double) = (0 until count).minBy { abs(centerOf(it) - x) }
    private fun nearestKey(row: List<TvKey>, x: Double) = row[nearest(row.size, x) { keyCenter(row, it) }].id
}
