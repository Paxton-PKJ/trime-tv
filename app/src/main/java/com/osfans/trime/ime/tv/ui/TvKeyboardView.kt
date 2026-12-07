// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvKey
import com.osfans.trime.ime.tv.focus.TvZone
import kotlin.math.roundToInt

/** Flat TV palette: solid fills, no borders or shadows except the focus ring. */
internal object TvPalette {
    val panel = Color.rgb(0x17, 0x19, 0x1D)
    val letter = Color.rgb(0x2B, 0x2F, 0x36)
    val number = Color.rgb(0x23, 0x27, 0x2F)
    val function = Color.rgb(0x22, 0x25, 0x2B)
    val accent = Color.rgb(0x3D, 0x8B, 0xFD)
    val focus = Color.WHITE
    val focusText = Color.rgb(0x10, 0x12, 0x16)
    val text = Color.rgb(0xF2, 0xF4, 0xF7)
    val muted = Color.rgb(0x9A, 0xA3, 0xAF)
}

internal enum class TvKeyRole { Letter, Number, Function, Primary, Candidate }

/**
 * Plain TextView: the IME window is not an AppCompat activity, and TV keys need no tinting
 * or emoji helpers, which are costly to build on a cold, uncompiled start.
 * Focus is a white fill with an accent ring and bold label, so it never relies on colour alone.
 */
@SuppressLint("AppCompatCustomView")
internal class TvKeyView(context: Context, val focusId: TvFocus, label: String, size: Float = 22f, role: TvKeyRole = TvKeyRole.Letter) : TextView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun focusStrokePx() = (1.5f * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private fun fill(color: Int, ring: Int = 0) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
        if (ring != 0) setStroke(focusStrokePx(), ring)
    }
    private val idle: Drawable = fill(when (role) {
        TvKeyRole.Letter -> TvPalette.letter
        TvKeyRole.Number -> TvPalette.number
        TvKeyRole.Function -> TvPalette.function
        TvKeyRole.Primary -> TvPalette.accent
        TvKeyRole.Candidate -> Color.TRANSPARENT
    })
    private val focused: Drawable = fill(TvPalette.focus, TvPalette.accent)
    private val idleText = if (role == TvKeyRole.Function) TvPalette.muted else TvPalette.text
    private var selectedState: Boolean? = null
    init {
        text = label
        contentDescription = "tv:${focusId.itemId}"
        textSize = size
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
        ellipsize = TextUtils.TruncateAt.END
        val horizontalPadding = dp(if (role == TvKeyRole.Candidate) 10 else 6)
        setPadding(horizontalPadding, 0, horizontalPadding, 0)
        isFocusable = false // The pure focus graph owns navigation; Android must not move the host editor.
        highlight(false)
    }
    fun highlight(selected: Boolean) {
        if (selectedState == selected) return
        selectedState = selected
        isSelected = selected
        background = if (selected) focused else idle
        setTextColor(if (selected) TvPalette.focusText else idleText)
        setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }
}

class TvKeyboardView(context: Context, private val activate: (TvFocus) -> Unit) : LinearLayout(context) {
    private val keys = mutableListOf<TvKeyView>()
    var keyTextSizeSp = 22f
        set(value) { field = value; keys.forEach { it.textSize = value } }
    init { orientation = VERTICAL }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** Every key has the same width; shorter rows are centred, matching [com.osfans.trime.ime.tv.focus.TvFocusModel]. */
    fun render(rows: List<List<TvKey>>, columns: Int = rows.maxOf { it.size }) {
        removeAllViews()
        keys.clear()
        rows.forEach { row ->
            val strip = LinearLayout(context).apply { weightSum = columns.toFloat() }
            val inset = (columns - row.size) / 2f
            if (inset > 0) strip.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, inset))
            row.forEach { key ->
                val role = if (key.id.length == 1 && key.id[0] in '0'..'9') TvKeyRole.Number else TvKeyRole.Letter
                val view = TvKeyView(context, TvFocus(TvZone.KEYS, key.id), key.label, keyTextSizeSp, role)
                view.setOnClickListener { activate(view.focusId) }
                keys.add(view)
                strip.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }
    fun highlight(focus: TvFocus) { keys.forEach { it.highlight(it.focusId == focus) } }
}
