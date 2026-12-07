// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

import org.junit.Assert.*
import io.kotest.core.spec.style.StringSpec

class TvNavigationTest : StringSpec({
    "everyKeyAndGlobalCandidateIsReachableWithoutPageButtons" {
        for (layout in TvLetterLayout.entries) {
            for (symbols in listOf(false, true)) {
                val capsConfigs = if (symbols) listOf(false to false) else listOf(false to false, true to false, true to true)
                for ((capsEnabled, capsActive) in capsConfigs) {
                    for (phone in listOf(false, true)) {
                        for (count in listOf(0, 1, 5, 9)) {
                            val model = TvFocusModel()
                            model.configure(symbols, phone, layout, capsEnabled, capsActive)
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
                }
            }
        }
    }

    "emptyCandidateStripIsSkippedAndVerticalEdgesStopWhileHorizontalFlanksWrap" {
        val model = TvFocusModel()
        model.configure(symbols = false, phoneAllowed = true, layout = TvLetterLayout.Qwerty)
        assertEquals("q", model.focus.itemId)
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals(TvFocus(TvZone.KEYS, "1"), model.move(TvDirection.UP))
        model.select(TvFocus(TvZone.ACTIONS, "phone"))
        assertEquals(TvFocus(TvZone.ACTIONS, "phone"), model.move(TvDirection.UP))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.UP))
        assertEquals(TvFocus(TvZone.ACTIONS, "phone"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.KEYS, "z"))
        assertEquals(TvFocus(TvZone.KEYS, "z"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "settings"))
        assertEquals(TvFocus(TvZone.ACTIONS, "settings"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "settings"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.ACTIONS, "symbols"))
        assertEquals(TvFocus(TvZone.ACTIONS, "space"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "symbols"), model.move(TvDirection.RIGHT))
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
        for ((keyId, flankId) in listOf("0" to "backspace", "p" to "cursor_left", "l" to "space", "m" to "editor")) {
            model.select(TvFocus(TvZone.KEYS, keyId))
            assertEquals(TvFocus(TvZone.ACTIONS, flankId), model.move(TvDirection.RIGHT))
            assertEquals(TvFocus(TvZone.KEYS, keyId), model.move(TvDirection.LEFT))
        }
        model.select(TvFocus(TvZone.ACTIONS, "backspace"))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_right"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "space"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "cursor_right"))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.UP))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.DOWN))
        assertEquals(TvFocus(TvZone.ACTIONS, "space"), model.move(TvDirection.DOWN))
        model.select(TvFocus(TvZone.ACTIONS, "cursor_right"))
        assertEquals(TvFocus(TvZone.ACTIONS, "cursor_left"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.KEYS, "p"), model.move(TvDirection.LEFT))
    }

    "englishCapsSlotPreservesAllLetterCentersAndNeverBecomesLastKey" {
        for (layout in TvLetterLayout.entries) {
            val chinese = TvFocusModel().apply { configure(false, true, layout, capsEnabled = false) }
            val englishLower = TvFocusModel().apply { configure(false, true, layout, capsEnabled = true, capsActive = false) }
            val englishUpper = TvFocusModel().apply { configure(false, true, layout, capsEnabled = true, capsActive = true) }

            assertFalse(chinese.rows.flatten().any { it.id == "caps" })
            val capsLower = englishLower.rows.last().first()
            val capsUpper = englishUpper.rows.last().first()
            assertEquals("caps", capsLower.id)
            assertEquals("小写", capsLower.label)
            assertEquals("大写", capsUpper.label)
            val expectedWidth = if (layout == TvLetterLayout.Qwerty) 1.5f else 1.0f
            assertEquals(expectedWidth, capsLower.width, 0.0001f)
            assertEquals(('A'..'Z').map { it.toString() }.toSet(), englishUpper.rows.drop(1).flatten().filter { it.id != "caps" }.map { it.label }.toSet())
            assertEquals(('a'..'z').map { it.toString() }.toSet(), englishUpper.rows.drop(1).flatten().filter { it.id != "caps" }.map { it.id }.toSet())

            for (r in 1..3) {
                val baseRow = chinese.rows[r]
                val engRow = englishLower.rows[r]
                baseRow.forEachIndexed { idx, key ->
                    val engIdx = engRow.indexOfFirst { it.id == key.id }
                    assertEquals("Center changed for ${key.id} in $layout", chinese.keyCenter(baseRow, idx), englishLower.keyCenter(engRow, engIdx), 1e-9)
                }
            }

            englishLower.select(TvFocus(TvZone.KEYS, "x"))
            englishLower.updateCandidates(listOf(0, 1))
            englishLower.select(TvFocus(TvZone.KEYS, "caps"))
            englishLower.move(TvDirection.LEFT)
            assertEquals(TvFocus(TvZone.ACTIONS, "settings"), englishLower.focus)
            englishLower.select(TvFocus(TvZone.ACTIONS, "phone"))
            englishLower.move(TvDirection.UP)
            assertEquals(TvFocus(TvZone.CANDIDATES, "candidate:0"), englishLower.focus)
            assertEquals(setOf("x"), englishLower.verticalPreviewKeys())
            assertEquals(TvFocus(TvZone.KEYS, "x"), englishLower.move(TvDirection.DOWN))
        }
    }

    "verticalPreviewKeysAndStickyAnchorStayConstantAcrossUpDownRoundTrips" {
        for (layout in TvLetterLayout.entries) {
            for ((capsEnabled, capsActive) in listOf(false to false, true to false, true to true)) {
                val model = TvFocusModel().apply { configure(false, true, layout, capsEnabled = capsEnabled, capsActive = capsActive) }
                model.updateCandidates(listOf(0, 1))
                for (rowIndex in model.rows.indices) {
                    for (key in model.rows[rowIndex]) {
                        val start = TvFocus(TvZone.KEYS, key.id)
                        model.select(start)
                        val preview = model.verticalPreviewKeys()
                        assertFalse(key.id in preview)
                        val rail = setOf(start.itemId) + preview
                        assertEquals("Rail should cover every row for ${key.id} ($layout, caps=$capsEnabled/$capsActive)", model.rows.size, rail.size)

                        // Single-step DOWN then UP, and UP then DOWN, must return to start and preserve the rail.
                        if (rowIndex < model.rows.lastIndex) {
                            val down = model.move(TvDirection.DOWN)
                            assertEquals(TvZone.KEYS, down.zone)
                            assertEquals(rail, setOf(down.itemId) + model.verticalPreviewKeys())
                            assertEquals(start, model.move(TvDirection.UP))
                            assertEquals(rail, setOf(model.focus.itemId) + model.verticalPreviewKeys())
                        }
                        if (rowIndex > 0) {
                            val up = model.move(TvDirection.UP)
                            assertEquals(TvZone.KEYS, up.zone)
                            assertEquals(rail, setOf(up.itemId) + model.verticalPreviewKeys())
                            assertEquals(start, model.move(TvDirection.DOWN))
                            assertEquals(rail, setOf(model.focus.itemId) + model.verticalPreviewKeys())
                        }

                        // Full vertical sweep down and back up preserves the rail at every step.
                        val downPath = mutableListOf(start.itemId)
                        repeat(model.rows.lastIndex - rowIndex) {
                            val next = model.move(TvDirection.DOWN)
                            assertEquals(rail, setOf(next.itemId) + model.verticalPreviewKeys())
                            downPath.add(next.itemId)
                        }
                        val upPath = mutableListOf(model.focus.itemId)
                        repeat(model.rows.lastIndex) {
                            val next = model.move(TvDirection.UP)
                            assertEquals(rail, setOf(next.itemId) + model.verticalPreviewKeys())
                            upPath.add(next.itemId)
                        }
                        repeat(rowIndex) {
                            val next = model.move(TvDirection.DOWN)
                            assertEquals(rail, setOf(next.itemId) + model.verticalPreviewKeys())
                        }
                        assertEquals(start, model.focus)
                        assertEquals(rail, upPath.toSet())
                    }
                }
                model.select(TvFocus(TvZone.ACTIONS, "language"))
                assertEquals(emptySet<String>(), model.verticalPreviewKeys())
            }
        }
    }

    "stickyVerticalRailRoundTripsEdgeColumnsAndPreservesAcrossCandidatesAndSwitchesOnHorizontalMove" {
        val model = TvFocusModel()
        model.configure(false, true, TvLetterLayout.Qwerty, capsEnabled = false)
        model.updateCandidates(listOf(0, 1, 2))

        for (expectedRail in listOf(listOf("1", "q", "a", "z"), listOf("0", "p", "l", "m"), listOf("6", "y", "h", "b"))) {
            model.select(TvFocus(TvZone.KEYS, expectedRail.first()))
            assertEquals(expectedRail.drop(1).toSet(), model.verticalPreviewKeys())
            for (expectedKey in expectedRail.drop(1)) {
                assertEquals(expectedKey, model.move(TvDirection.DOWN).itemId)
                assertEquals(expectedRail.toSet(), setOf(model.focus.itemId) + model.verticalPreviewKeys())
            }
            for (expectedKey in expectedRail.dropLast(1).reversed()) {
                assertEquals(expectedKey, model.move(TvDirection.UP).itemId)
                assertEquals(expectedRail.toSet(), setOf(model.focus.itemId) + model.verticalPreviewKeys())
            }
        }

        // Entering candidates from a mid-column key after descending, browsing candidates, and returning keeps the rail.
        model.select(TvFocus(TvZone.KEYS, "1"))
        assertEquals("q", model.move(TvDirection.DOWN).itemId)
        assertEquals("a", model.move(TvDirection.DOWN).itemId)
        assertEquals("symbols", model.move(TvDirection.LEFT).itemId)
        assertEquals("language", model.move(TvDirection.UP).itemId)
        assertEquals("phone", model.move(TvDirection.UP).itemId)
        assertEquals("candidate:0", model.move(TvDirection.UP).itemId)
        assertEquals("candidate:1", model.move(TvDirection.RIGHT).itemId)
        assertEquals("a", model.move(TvDirection.DOWN).itemId)
        assertEquals(setOf("1", "q", "z"), model.verticalPreviewKeys())
        assertEquals("z", model.move(TvDirection.DOWN).itemId)
        assertEquals("a", model.move(TvDirection.UP).itemId)
        assertEquals("q", model.move(TvDirection.UP).itemId)
        assertEquals("1", model.move(TvDirection.UP).itemId)

        // Entering candidates from row 0 and returning also preserves the sticky rail.
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        assertEquals("z", model.focus.itemId)
        assertEquals("a", model.move(TvDirection.UP).itemId)
        assertEquals("q", model.move(TvDirection.UP).itemId)
        assertEquals("1", model.move(TvDirection.UP).itemId)
        assertEquals("candidate:0", model.move(TvDirection.UP).itemId)
        assertEquals("candidate:1", model.move(TvDirection.RIGHT).itemId)
        assertEquals("candidate:2", model.move(TvDirection.RIGHT).itemId)
        assertEquals("1", model.move(TvDirection.DOWN).itemId)
        assertEquals(setOf("q", "a", "z"), model.verticalPreviewKeys())

        // Only horizontal movement switches the vertical rail to the new key's column.
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        assertEquals("z", model.focus.itemId)
        assertEquals("x", model.move(TvDirection.RIGHT).itemId)
        assertEquals(setOf("3", "e", "d"), model.verticalPreviewKeys())
        assertEquals("d", model.move(TvDirection.UP).itemId)

        // Alphabet edge columns round-trip cleanly as well.
        model.configure(false, true, TvLetterLayout.Alphabet, capsEnabled = false)
        for (expectedRail in listOf(listOf("1", "a", "j", "s"), listOf("0", "i", "r", "z"))) {
            model.select(TvFocus(TvZone.KEYS, expectedRail.first()))
            assertEquals(expectedRail.drop(1).toSet(), model.verticalPreviewKeys())
            for (expectedKey in expectedRail.drop(1)) {
                assertEquals(expectedKey, model.move(TvDirection.DOWN).itemId)
            }
            for (expectedKey in expectedRail.dropLast(1).reversed()) {
                assertEquals(expectedKey, model.move(TvDirection.UP).itemId)
            }
        }

        // Toggling capsActive preserves the sticky vertical rail when the focused key stays at the same center.
        model.configure(false, true, TvLetterLayout.Qwerty, capsEnabled = true, capsActive = false)
        model.select(TvFocus(TvZone.KEYS, "1"))
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        model.move(TvDirection.DOWN)
        assertEquals("caps", model.focus.itemId)
        assertEquals(setOf("1", "q", "a"), model.verticalPreviewKeys())
        model.configure(false, true, TvLetterLayout.Qwerty, capsEnabled = true, capsActive = true)
        assertEquals("caps", model.focus.itemId)
        assertEquals(setOf("1", "q", "a"), model.verticalPreviewKeys())
        assertEquals("a", model.move(TvDirection.UP).itemId)
        assertEquals("q", model.move(TvDirection.UP).itemId)
        assertEquals("1", model.move(TvDirection.UP).itemId)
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
        assertEquals(TvFocus(TvZone.ACTIONS, "editor"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "settings"), model.move(TvDirection.RIGHT))
        assertEquals(TvFocus(TvZone.KEYS, "z"), model.move(TvDirection.RIGHT))
        model.select(TvFocus(TvZone.ACTIONS, "language"))
        assertEquals(TvFocus(TvZone.ACTIONS, "backspace"), model.move(TvDirection.LEFT))
        assertEquals(TvFocus(TvZone.ACTIONS, "language"), model.move(TvDirection.RIGHT))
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
