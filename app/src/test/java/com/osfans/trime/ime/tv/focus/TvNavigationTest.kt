// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import org.junit.Assert.*
import io.kotest.core.spec.style.StringSpec

class TvNavigationTest : StringSpec({
    "everyKeyAndGlobalCandidateIsReachableWithoutPageButtons" {
        for (symbols in listOf(false, true)) for (phone in listOf(false, true)) for (count in listOf(0, 1, 5, 9)) {
            val model = TvFocusModel()
            model.configure(symbols, phone)
            model.updateCandidates((35 until 35 + count).toList())
            val seen = mutableSetOf(model.focus)
            val queue = ArrayDeque<TvFocus>().apply { add(model.focus) }
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (direction in TvDirection.entries) {
                    model.select(current)
                    val next = model.move(direction)
                    if (seen.add(next)) queue.add(next)
                }
            }
            assertEquals(model.allFocuses().toSet(), seen)
        }
    }

    "emptyCandidateStripIsSkippedAndRowEdgesStop" {
        val model = TvFocusModel()
        assertEquals("q", model.move(TvDirection.LEFT).itemId)
        assertEquals(TvZone.ACTIONS, model.move(TvDirection.UP).zone)
    }

    "candidatesRestoreTheOriginalLetterAndLatePagesDoNotStealFocus" {
        val model = TvFocusModel()
        model.select(TvFocus(TvZone.KEYS, "t"))
        model.updateCandidates((35..39).toList())
        model.move(TvDirection.UP)
        model.move(TvDirection.RIGHT)
        assertEquals("t", model.move(TvDirection.DOWN).itemId)
        model.updateCandidates((40..44).toList(), 40)
        assertEquals("t", model.focus.itemId)
        model.move(TvDirection.UP)
        assertEquals("candidate:40", model.focus.itemId)
        model.updateCandidates((45..49).toList(), 49)
        assertEquals("candidate:49", model.focus.itemId)
        model.updateCandidates(emptyList())
        assertEquals("t", model.focus.itemId)
    }

    "confirmationAndItsReleaseNeverActivateTwice" {
        val router = TvKeyRouter()
        assertTrue(router.down(TvRemoteKey.CONFIRM, 0, 0, true).activate)
        assertFalse(router.down(TvRemoteKey.CONFIRM, 800, 4, true).activate)
        assertEquals(TvKeyResult(true), router.up(TvRemoteKey.CONFIRM))
        assertFalse(router.up(TvRemoteKey.CONFIRM).consumed)
    }

    "backReleaseIsOwnedAfterHidingButNewHostKeysPassThrough" {
        val router = TvKeyRouter()
        router.down(TvRemoteKey.BACK, 0, 0, true)
        router.suspendPresses()
        assertEquals(TvKeyResult(true), router.down(TvRemoteKey.BACK, 600, 1, false))
        assertEquals(TvKeyResult(true), router.up(TvRemoteKey.BACK))
        assertFalse(router.down(TvRemoteKey.LEFT, 700, 0, false).consumed)
    }

    "deletionHasDelayAndRateLimitAndReleaseIsConsumed" {
        val router = TvKeyRouter()
        assertTrue(router.down(TvRemoteKey.CONFIRM, 0, 0, true, true).activate)
        assertFalse(router.down(TvRemoteKey.CONFIRM, 449, 1, true, true).activate)
        assertTrue(router.down(TvRemoteKey.CONFIRM, 450, 2, true, true).activate)
        assertFalse(router.down(TvRemoteKey.CONFIRM, 549, 3, true, true).activate)
        assertTrue(router.down(TvRemoteKey.CONFIRM, 550, 4, true, true).activate)
        assertFalse(router.down(TvRemoteKey.CONFIRM, 650, 5, true, false).activate)
        assertTrue(router.up(TvRemoteKey.CONFIRM).consumed)
    }

    "directionRepeatsAreThrottledAndSuspendOnEditorChange" {
        val router = TvKeyRouter()
        assertTrue(router.down(TvRemoteKey.RIGHT, 0, 0, true).activate)
        assertFalse(router.down(TvRemoteKey.RIGHT, 50, 1, true).activate)
        assertTrue(router.down(TvRemoteKey.RIGHT, 100, 2, true).activate)
        router.suspendPresses()
        assertFalse(router.down(TvRemoteKey.RIGHT, 200, 3, true).activate)
        assertTrue(router.up(TvRemoteKey.RIGHT).consumed)
    }
})
