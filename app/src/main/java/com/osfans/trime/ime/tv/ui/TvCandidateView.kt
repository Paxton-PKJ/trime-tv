// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.ime.tv.candidates.CandidateUiState
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvZone

/** A single measured row; labels may ellipsize, while the source retains the full candidate text. */
class TvCandidateView(context: Context, private val activate: (TvFocus) -> Unit) : LinearLayout(context) {
    private val keys = mutableListOf<TvKeyView>()
    private val normal = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private val bold = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private val leftArrow = createArrow("‹")
    private val rightArrow = createArrow("›")
    private val cellsContainer = LinearLayout(context).apply {
        orientation = HORIZONTAL
        isFocusable = false
    }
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
    private fun createArrow(symbol: String) = TextView(context).apply {
        text = symbol
        textSize = candidateTextSizeSp
        setTypeface(null, Typeface.BOLD)
        setTextColor(TvPalette.accent)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.INVISIBLE
    }
    init {
        orientation = HORIZONTAL
        isFocusable = false
        val arrowWidth = dp(ARROW_WIDTH_DP)
        addView(leftArrow, LayoutParams(arrowWidth, LayoutParams.MATCH_PARENT))
        addView(cellsContainer, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(rightArrow, LayoutParams(arrowWidth, LayoutParams.MATCH_PARENT))
        updatePaints()
    }
    private fun updatePaints() {
        normal.textSize = candidateTextSizeSp * resources.displayMetrics.scaledDensity
        normal.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        bold.textSize = normal.textSize
        bold.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        leftArrow.textSize = candidateTextSizeSp
        rightArrow.textSize = candidateTextSizeSp
    }
    /** Configuration can change scaledDensity without changing our persisted preset. */
    fun refreshTextMetrics() { updatePaints(); notifyGeometry() }
    fun measureCandidate(text: String): Int = kotlin.math.ceil(maxOf(normal.measureText(text), bold.measureText(text)).toDouble())
        .coerceIn(1.0, Int.MAX_VALUE.toDouble()).toInt()

    private fun notifyGeometry() {
        val total = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val available = (total - 2 * dp(ARROW_WIDTH_DP)).coerceAtLeast(0)
        onGeometryChanged?.invoke(available, dp(10).coerceAtMost(available), dp(4).coerceAtMost(available))
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) notifyGeometry()
    }
    fun render(state: CandidateUiState) {
        cellsContainer.removeAllViews()
        keys.clear()
        contentDescription = state.error ?: if (state.pending) "候选加载中" else "候选"
        leftArrow.visibility = if (state.hasPreviousPage) View.VISIBLE else View.INVISIBLE
        rightArrow.visibility = if (state.hasNextPage) View.VISIBLE else View.INVISIBLE
        val available = (width - paddingLeft - paddingRight - 2 * dp(ARROW_WIDTH_DP)).coerceAtLeast(0)
        state.line?.cells?.forEachIndexed { index, cell ->
            val key = TvKeyView(context, TvFocus(TvZone.CANDIDATES, "candidate:${cell.candidate.globalIndex}"), cell.candidate.text, candidateTextSizeSp, TvKeyRole.Candidate)
            key.setOnClickListener { activate(key.focusId) }
            keys.add(key)
            cellsContainer.addView(key, LayoutParams(cell.cellWidthPx, LayoutParams.MATCH_PARENT).apply {
                if (index > 0) leftMargin = dp(4).coerceAtMost(available)
                topMargin = dp(2)
                bottomMargin = dp(2)
            })
        }
    }
    fun highlight(focus: TvFocus) {
        keys.forEach { it.highlight(it.focusId == focus) }
    }
    companion object {
        private const val ARROW_WIDTH_DP = 22
    }
}
