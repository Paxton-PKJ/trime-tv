// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.focus

enum class TvRemoteKey { LEFT, RIGHT, UP, DOWN, CONFIRM, BACK, DELETE }
data class TvKeyResult(val consumed: Boolean, val activate: Boolean = false)

/** Down owns an entire physical press, even when its action hides/replaces the window. */
class TvKeyRouter {
    private data class Press(val started: Long, var last: Long, val repeating: Boolean, var suspended: Boolean = false)
    private val pressed = mutableMapOf<TvRemoteKey, Press>()

    fun down(key: TvRemoteKey, time: Long, repeat: Int, visible: Boolean, repeatActivation: Boolean = false): TvKeyResult {
        if (!visible) return TvKeyResult(key in pressed)
        val old = pressed[key]
        if (repeat == 0) {
            pressed[key] = Press(time, time, repeatActivation)
            return TvKeyResult(true, true)
        }
        if (old == null || old.suspended) return TvKeyResult(true)
        val direction = key in setOf(TvRemoteKey.LEFT, TvRemoteKey.RIGHT, TvRemoteKey.UP, TvRemoteKey.DOWN)
        val deletion = key == TvRemoteKey.DELETE || (key == TvRemoteKey.CONFIRM && old.repeating && repeatActivation)
        val allowed = when {
            direction -> time - old.last >= 100
            deletion -> time - old.started >= 450 && time - old.last >= 100
            else -> false
        }
        if (allowed) old.last = time
        return TvKeyResult(true, allowed)
    }

    // Actions happen on down; up (including cancelled up) never activates anything.
    fun up(key: TvRemoteKey): TvKeyResult = TvKeyResult(pressed.remove(key) != null)

    fun suspendPresses() { pressed.values.forEach { it.suspended = true } }
}
