// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.candidates

import io.kotest.core.spec.style.StringSpec
import org.junit.Assert.*

class CandidateLinePagerTest : StringSpec({
    "greedy complete words fill the line" {
        val items = listOf(30, 50, 40).mapIndexed { i, width -> MeasuredCandidate(i, "词$i", width) }
        val line = CandidateLinePager.pack(0, 100, items, 4, 4)!!
        assertEquals(listOf(0, 1), line.cells.map { it.candidate.globalIndex })
        assertEquals(100, line.cells.sumOf { it.cellWidthPx } + 4)
        assertEquals(2, line.endExclusive)
    }
    "zero container is empty and a long word occupies one clipped cell" {
        val item = listOf(MeasuredCandidate(7, "一个很长的完整词", Int.MAX_VALUE))
        assertNull(CandidateLinePager.pack(7, 0, item, 0, 0))
        val cell = CandidateLinePager.pack(7, 100, item, 4, 4)!!.cells.single()
        assertEquals(item.single().text, cell.candidate.text)
        assertEquals(100, cell.cellWidthPx)
    }
    "previous page keeps a fixed right boundary" {
        val items = (99968 until 100000).map { MeasuredCandidate(it, "$it", 30) }
        val line = CandidateLinePager.packPrevious(100000, 100, items, 4, 4)!!
        assertEquals(99998, line.start)
        assertEquals(100000, line.endExclusive)
        assertEquals(100, line.cells.sumOf { it.cellWidthPx } + 4)
    }
    "zero measurements have positive cells and invalid geometry and gaps are rejected" {
        val items = (0..9).map { MeasuredCandidate(it, "", 0) }
        assertEquals(10, CandidateLinePager.pack(0, 10, items, 0, 0)!!.endExclusive)
        for ((width, padding, gap) in listOf(Triple(-1, 0, 0), Triple(10, -1, 0), Triple(10, 11, 0), Triple(10, 0, 11))) {
            assertThrows(IllegalArgumentException::class.java) { CandidateLinePager.pack(0, width, items, padding, gap) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            CandidateLinePager.pack(0, 100, listOf(items[0], items[2]), 0, 0)
        }
    }
})
