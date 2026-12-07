// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextPaint
import android.widget.LinearLayout
import com.osfans.trime.ime.tv.candidates.CandidateUiState
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvZone

/** A single measured row; labels may ellipsize, while the source retains the full candidate text. */
class TvCandidateView(context: Context, private val activate: (TvFocus) -> Unit) : LinearLayout(context) {
    private val keys = mutableListOf<TvKeyView>()
    private val normal = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private val bold = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    var onGeometryChanged: ((availablePx: Int, paddingPx: Int, gapPx: Int) -> Unit)? = null
    var candidateTextSizeSp = 24f
        set(value) {
            require(value.isFinite() && value > 0)
            if (field == value) return
            field = value
            updatePaints()
            notifyGeometry()
        }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    init {
        orientation = HORIZONTAL
        isFocusable = false
        updatePaints()
    }
    private fun updatePaints() {
        normal.textSize = candidateTextSizeSp * resources.displayMetrics.scaledDensity
        normal.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        bold.textSize = normal.textSize
        bold.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    /** Configuration can change scaledDensity without changing our persisted preset. */
    fun refreshTextMetrics() { updatePaints(); notifyGeometry() }
    fun measureCandidate(text: String): Int = kotlin.math.ceil(maxOf(normal.measureText(text), bold.measureText(text)).toDouble())
        .coerceIn(1.0, Int.MAX_VALUE.toDouble()).toInt()

    private fun notifyGeometry() {
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        onGeometryChanged?.invoke(available, dp(6).coerceAtMost(available), dp(4).coerceAtMost(available))
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) notifyGeometry()
    }
    fun render(state: CandidateUiState) {
        removeAllViews()
        keys.clear()
        contentDescription = state.error ?: if (state.pending) "候选加载中" else "候选"
        state.line?.cells?.forEachIndexed { index, cell ->
            val key = TvKeyView(context, TvFocus(TvZone.CANDIDATES, "candidate:${cell.candidate.globalIndex}"), cell.candidate.text, candidateTextSizeSp, TvKeyRole.Candidate)
            key.setOnClickListener { activate(key.focusId) }
            keys.add(key)
            addView(key, LayoutParams(cell.cellWidthPx, LayoutParams.MATCH_PARENT).apply {
                if (index > 0) leftMargin = dp(4).coerceAtMost(width)
                topMargin = dp(2)
                bottomMargin = dp(2)
            })
        }
    }
    fun highlight(focus: TvFocus) {
        keys.forEach { it.highlight(it.focusId == focus) }
    }
}
