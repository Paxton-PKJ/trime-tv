// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import org.junit.Assert.*
import io.kotest.core.spec.style.StringSpec

class TvNavigationTest : StringSpec({
    "everyKeyAndGlobalCandidateIsReachableWithoutPageButtons" {
        for (layout in TvLetterLayout.entries) for (symbols in listOf(false, true)) for (phone in listOf(false, true)) for (count in listOf(0, 1, 5, 9)) {
            val model = TvFocusModel()
            model.configure(symbols, phone, layout)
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
        model.configure(symbols = false, phoneAllowed = true, layout = TvLetterLayout.Qwerty)
        assertEquals("q", model.focus.itemId)
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.LEFT))
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals(TvFocus(TvZone.KEYS, "1"), model.move(TvDirection.UP))
        model.select(TvFocus(TvZone.ACTIONS, "phone"))
        assertEquals(TvFocus(TvZone.ACTIONS, "phone"), model.move(TvDirection.UP))
        model.select(TvFocus(TvZone.ACTIONS, "backspace"))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.UP))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.KEYS, "z"))
        assertEquals(TvFocus(TvZone.KEYS, "z"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "settings"))
        assertEquals(TvFocus(TvZone.ACTIONS, "settings"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "editor"))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.RIGHT))
    }

    "candidatesRestoreTheOriginalLetterAndLatePagesDoNotStealFocus" {
        val model = TvFocusModel()
        model.select(TvFocus(TvZone.KEYS, "5"))
        model.updateCandidates((35..39).toList())
        assertEquals("candidate:35", model.move(TvDirection.UP).itemId)
        assertEquals("candidate:36", model.move(TvDirection.RIGHT).itemId)
        assertEquals("5", model.move(TvDirection.DOWN).itemId)
        model.updateCandidates((40..44).toList(), 40)
        assertEquals("5", model.focus.itemId)
        model.move(TvDirection.UP)
        assertEquals("candidate:40", model.focus.itemId)
        model.updateCandidates((45..49).toList(), 49)
        assertEquals("candidate:49", model.focus.itemId)
        model.updateCandidates(emptyList())
        assertEquals("5", model.focus.itemId)
        // Entering candidates from flank row 0 still restores the last character key.
        model.select(TvFocus(TvZone.KEYS, "t"))
        model.updateCandidates((35..39).toList())
        model.select(TvFocus(TvZone.ACTIONS, "phone"))
        assertEquals("candidate:35", model.move(TvDirection.UP).itemId)
        assertEquals("t", model.move(TvDirection.DOWN).itemId)
    }

    "alphabetLayoutHasPermanentNumberRowAndAToZInReadingOrder" {
        assertEquals("1234567890", TvKeyboardLayout.qwerty.first().joinToString("") { it.id })
        assertEquals("1234567890", TvKeyboardLayout.alphabet.first().joinToString("") { it.id })
        assertEquals("abcdefghijklmnopqrstuvwxyz", TvKeyboardLayout.alphabet.drop(1).flatten().joinToString("") { it.id })
        assertEquals(TvKeyboardLayout.qwerty.flatten().map { it.id }.toSet(), TvKeyboardLayout.alphabet.flatten().map { it.id }.toSet())
        assertEquals(TvKeyboardLayout.qwerty.size, TvKeyboardLayout.alphabet.size)
    }

    "switchingLayoutKeepsTheFocusedKeyAndPanelOmitsLayoutAndModalCursorKeys" {
        val model = TvFocusModel()
        model.configure(false, true, TvLetterLayout.Qwerty)
        model.select(TvFocus(TvZone.KEYS, "m"))
        model.configure(false, true, TvLetterLayout.Alphabet)
        assertEquals(TvFocus(TvZone.KEYS, "m"), model.focus)
        assertFalse(model.actions.any { it.id == "layout" || it.id == "cursor" })
        model.configure(true, true, TvLetterLayout.Alphabet)
        assertFalse(model.actions.any { it.id == "layout" || it.id == "cursor" })
    }

    "verticalMovesFollowTheCentredRows" {
        val model = TvFocusModel()
        model.configure(false, false, TvLetterLayout.Qwerty)
        model.select(TvFocus(TvZone.KEYS, "9"))
        assertEquals("o", model.move(TvDirection.DOWN).itemId)
        assertEquals("k", model.move(TvDirection.DOWN).itemId)
        assertEquals("m", model.move(TvDirection.DOWN).itemId)
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals("q", model.move(TvDirection.DOWN).itemId)
        assertEquals("a", model.move(TvDirection.DOWN).itemId)
        assertEquals("z", model.move(TvDirection.DOWN).itemId)
        model.configure(false, false, TvLetterLayout.Alphabet)
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals("a", model.move(TvDirection.DOWN).itemId)
        assertEquals("j", model.move(TvDirection.DOWN).itemId)
        assertEquals("s", model.move(TvDirection.DOWN).itemId)
        model.select(TvFocus(TvZone.KEYS, "0"))
        assertEquals("i", model.move(TvDirection.DOWN).itemId)
        assertEquals("r", model.move(TvDirection.DOWN).itemId)
        assertEquals("z", model.move(TvDirection.DOWN).itemId)
    }

    "flanksAlignOneToOneWithFourRowsAndCursorPairNavigatesInBothDirections" {
        val model = TvFocusModel()
        model.configure(false, true, TvLetterLayout.Qwerty)
        for ((keyId, flankId) in listOf("1" to "phone", "q" to "language", "a" to "symbols", "z" to "settings")) {
            model.select(TvFocus(TvZone.KEYS, keyId))
            assertEquals(TvFocus(TvZone.ACTIONS, flankId), model.move(TvDirection.LEFT))
            assertEquals(TvFocus(TvZone.KEYS, keyId), model.move(TvDirection.RIGHT))
        }
        for ((keyId, flankId) in listOf("0" to "backspace", "p" to "space", "l" to "cursor_left", "m" to "editor")) {
            model.select(TvFocus(TvZone.KEYS, keyId))
            assertEquals(TvFocus(TvZone.ACTIONS, flankId), model.move(TvDirection.RIGHT))
            assertEquals(TvFocus(TvZone.KEYS, keyId), model.move(TvDirection.LEFT))
        }
        model.select(TvFocus(TvZone.ACTIONS, "backspace"))
        assertEquals(TvFocus(TvZone.ACTIONS, "space"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "cursor_right"))
        assertEquals(TvFocus(TvZone.ACTIONS, "space"), model.move(TvDirection.UP))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.KEYS, "l"), model.move(TvDirection.LEFT))
    }

    "passwordModeOmitsPhoneAndMapsThreeLeftFlankKeysCleanly" {
        val model = TvFocusModel()
        model.configure(false, false, TvLetterLayout.Qwerty)
        assertEquals(listOf("language", "symbols", "settings"), model.leftFlank.flatten().map { it.id })
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.KEYS, "1"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.KEYS, "a"))
        assertEquals(TvFocus(TvZone.ACTIONS, "symbols"), model.move(TvDirection.LEFT))
        model.select(TvFocus(TvZone.KEYS, "z"))
        assertEquals(TvFocus(TvZone.ACTIONS, "settings"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.KEYS, "z"), model.move(TvDirection.RIGHT))
    }

    "symbolModeKeepsNumberIdsAndAllOriginalPunctuationWithinTenColumns" {
        assertEquals("1234567890", TvKeyboardLayout.symbols.first().joinToString("") { it.id })
        assertTrue(TvKeyboardLayout.symbols.all { it.size <= 10 })
        val texts = TvKeyboardLayout.symbols.drop(1).flatten().mapNotNull { it.text }.toSet()
        for (ch in "@#￥%&*-+=，。？！.,?!") {
            assertTrue("Missing symbol $ch", ch.toString() in texts)
        }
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
