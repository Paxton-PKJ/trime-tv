// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.osfans.trime.core.Candidates
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvZone

/** Scroll the focused candidate into view instead of squeezing long words into tiny cells. */
class TvCandidateView(context: Context, private val activate: (TvFocus) -> Unit) : HorizontalScrollView(context) {
    private val strip = LinearLayout(context)
    private val keys = mutableListOf<TvKeyView>()
    init {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        addView(strip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }
    fun render(menu: Candidates.Paged) {
        strip.removeAllViews()
        keys.clear()
        fun add(id: String, label: String) {
            val key = TvKeyView(context, TvFocus(TvZone.CANDIDATES, id), label, 24f)
            key.minWidth = (100 * resources.displayMetrics.density).toInt()
            key.setOnClickListener { activate(key.focusId) }
            keys.add(key)
            strip.addView(key, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { setMargins(4, 2, 4, 2) })
        }
        if (menu.candidates.isNotEmpty()) {
            if (menu.hasPrevPage) add("previous", "‹ 上页")
            menu.candidates.forEachIndexed { index, candidate -> add("candidate:$index", candidate.text) }
            if (menu.hasNextPage) add("next", "下页 ›")
        }
    }
    fun highlight(focus: TvFocus) {
        keys.forEach { it.highlight(it.focusId == focus) }
        keys.find { it.focusId == focus }?.let { key ->
            post { smoothScrollTo((key.left - (width - key.width) / 2).coerceAtLeast(0), 0) }
        }
    }
}
