// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.candidates

data class MeasuredCandidate(val globalIndex: Int, val text: String, val widthPx: Int)
data class CandidateCell(val candidate: MeasuredCandidate, val cellWidthPx: Int)
data class CandidateLine(val start: Int, val endExclusive: Int, val cells: List<CandidateCell>)

/** Geometry only: a cell always contains one complete candidate, even when its label is ellipsized. */
object CandidateLinePager {
    internal fun validate(availablePx: Int, paddingPx: Int, gapPx: Int) {
        require(availablePx >= 0)
        require(paddingPx in 0..availablePx && gapPx in 0..availablePx)
    }

    internal fun width(candidate: MeasuredCandidate, paddingPx: Int): Long =
        maxOf(1, candidate.widthPx).toLong() + 2L * paddingPx

    private fun validateCandidates(candidates: List<MeasuredCandidate>) {
        require(candidates.all { it.globalIndex >= 0 && it.globalIndex < Int.MAX_VALUE })
        require(candidates.zipWithNext().all { (a, b) -> b.globalIndex.toLong() == a.globalIndex.toLong() + 1 })
    }

    fun pack(start: Int, availablePx: Int, candidates: List<MeasuredCandidate>, paddingPx: Int, gapPx: Int): CandidateLine? {
        require(start >= 0)
        validate(availablePx, paddingPx, gapPx)
        if (availablePx == 0) return null
        validateCandidates(candidates)
        val selected = mutableListOf<MeasuredCandidate>()
        var used = 0L
        for (candidate in candidates.dropWhile { it.globalIndex < start }) {
            require(candidate.globalIndex == start + selected.size)
            val next = width(candidate, paddingPx) + if (selected.isEmpty()) 0 else gapPx.toLong()
            if (selected.isNotEmpty() && used + next > availablePx) break
            selected.add(candidate)
            used += next
            if (used >= availablePx) break
        }
        return distribute(selected, availablePx, paddingPx, gapPx)
    }

    fun packPrevious(endExclusive: Int, availablePx: Int, candidates: List<MeasuredCandidate>, paddingPx: Int, gapPx: Int): CandidateLine? {
        require(endExclusive >= 0)
        validate(availablePx, paddingPx, gapPx)
        if (availablePx == 0) return null
        validateCandidates(candidates)
        val selected = mutableListOf<MeasuredCandidate>()
        var used = 0L
        for (candidate in candidates.asReversed().dropWhile { it.globalIndex >= endExclusive }) {
            require(candidate.globalIndex == endExclusive - selected.size - 1)
            val next = width(candidate, paddingPx) + if (selected.isEmpty()) 0 else gapPx.toLong()
            if (selected.isNotEmpty() && used + next > availablePx) break
            selected.add(candidate)
            used += next
            if (used >= availablePx) break
        }
        return distribute(selected.asReversed(), availablePx, paddingPx, gapPx)
    }

    private fun distribute(items: List<MeasuredCandidate>, available: Int, padding: Int, gap: Int): CandidateLine? {
        if (items.isEmpty()) return null
        val widths = items.map { minOf(available.toLong(), width(it, padding)).toInt() }
        val remaining = available - widths.sum() - gap * (items.size - 1)
        val cells = items.mapIndexed { index, candidate ->
            CandidateCell(candidate, widths[index] + remaining / items.size + if (index < remaining % items.size) 1 else 0)
        }
        return CandidateLine(items.first().globalIndex, items.last().globalIndex + 1, cells)
    }
}
