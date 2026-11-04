// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvKey
import com.osfans.trime.ime.tv.focus.TvZone

internal class TvKeyView(context: Context, val focusId: TvFocus, label: String, size: Float = 22f) : AppCompatTextView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    init {
        text = label
        contentDescription = "tv:${focusId.itemId}"
        textSize = size
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(6), 0, dp(6), 0)
        isFocusable = false // The pure focus graph owns navigation; Android must not move the host editor.
        highlight(false)
    }
    fun highlight(selected: Boolean) {
        isSelected = selected
        setTextColor(if (selected) Color.rgb(12, 24, 38) else Color.WHITE)
        setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(if (selected) Color.rgb(156, 222, 255) else Color.rgb(43, 55, 72))
            setStroke(dp(if (selected) 3 else 1), if (selected) Color.WHITE else Color.rgb(75, 91, 110))
        }
    }
}

class TvKeyboardView(context: Context, private val activate: (TvFocus) -> Unit) : LinearLayout(context) {
    private val keys = mutableListOf<TvKeyView>()
    var keyTextSizeSp = 22f
        set(value) { field = value; keys.forEach { it.textSize = value } }
    init { orientation = VERTICAL }

    fun render(rows: List<List<TvKey>>) {
        removeAllViews()
        keys.clear()
        rows.forEach { row ->
            val strip = LinearLayout(context)
            row.forEach { key ->
                val view = TvKeyView(context, TvFocus(TvZone.KEYS, key.id), key.label, keyTextSizeSp)
                view.setOnClickListener { activate(view.focusId) }
                keys.add(view)
                strip.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(3, 3, 3, 3) })
            }
            addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }
    fun highlight(focus: TvFocus) { keys.forEach { it.highlight(it.focusId == focus) } }
}
