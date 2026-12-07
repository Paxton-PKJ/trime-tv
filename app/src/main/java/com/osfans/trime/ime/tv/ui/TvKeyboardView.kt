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

/** Flat TV palette: solid fills, no borders or shadows except the focus/preview ring. */
internal object TvPalette {
    val panel = Color.rgb(0x17, 0x19, 0x1D)
    val letter = Color.rgb(0x2B, 0x2F, 0x36)
    val number = Color.rgb(0x23, 0x27, 0x2F)
    val function = Color.rgb(0x22, 0x25, 0x2B)
    val activeFunction = Color.rgb(0x2E, 0x38, 0x48)
    val activeFunctionText = Color.rgb(0x7A, 0xB4, 0xFF)
    val previewFill = Color.rgb(0x2F, 0x37, 0x44)
    val previewRing = Color.argb(0x88, 0x3D, 0x8B, 0xFD)
    val accent = Color.rgb(0x3D, 0x8B, 0xFD)
    val focus = Color.WHITE
    val focusText = Color.rgb(0x10, 0x12, 0x16)
    val text = Color.rgb(0xF2, 0xF4, 0xF7)
    val muted = Color.rgb(0x9A, 0xA3, 0xAF)
}

internal enum class TvKeyRole { Letter, Number, Function, ActiveFunction, Primary, Candidate }

/**
 * Plain TextView: the IME window is not an AppCompat activity, and TV keys need no tinting
 * or emoji helpers, which are costly to build on a cold, uncompiled start.
 * Focus is a white fill with an accent ring and bold label, so it never relies on colour alone.
 */
@SuppressLint("AppCompatCustomView")
internal class TvKeyView(
    context: Context,
    val focusId: TvFocus,
    label: String,
    size: Float = 22f,
    private val role: TvKeyRole = TvKeyRole.Letter,
) : TextView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun focusStrokePx() = (1.5f * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private fun previewStrokePx() = resources.displayMetrics.density.roundToInt().coerceAtLeast(1)
    private fun fill(color: Int, ring: Int = 0, strokeWidth: Int = focusStrokePx()) = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
        if (ring != 0) setStroke(strokeWidth, ring)
    }
    private val idle: Drawable = fill(when (role) {
        TvKeyRole.Letter -> TvPalette.letter
        TvKeyRole.Number -> TvPalette.number
        TvKeyRole.Function -> TvPalette.function
        TvKeyRole.ActiveFunction -> TvPalette.activeFunction
        TvKeyRole.Primary -> TvPalette.accent
        TvKeyRole.Candidate -> Color.TRANSPARENT
    })
    private val previewedDrawable: Drawable = fill(TvPalette.previewFill, TvPalette.previewRing, previewStrokePx())
    private val focused: Drawable = fill(TvPalette.focus, TvPalette.accent)
    private val idleText = when (role) {
        TvKeyRole.Function -> TvPalette.muted
        TvKeyRole.ActiveFunction -> TvPalette.activeFunctionText
        else -> TvPalette.text
    }
    private val idleTypeface = if (role == TvKeyRole.ActiveFunction) Typeface.BOLD else Typeface.NORMAL
    private var selectedState: Boolean? = null
    private var previewedState: Boolean? = null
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
    fun highlight(selected: Boolean, previewed: Boolean = false) {
        val effectivePreview = !selected && previewed
        if (selectedState == selected && previewedState == effectivePreview) return
        selectedState = selected
        previewedState = effectivePreview
        isSelected = selected
        background = when {
            selected -> focused
            effectivePreview -> previewedDrawable
            else -> idle
        }
        setTextColor(if (selected) TvPalette.focusText else idleText)
        setTypeface(null, if (selected) Typeface.BOLD else idleTypeface)
    }
}

class TvKeyboardView(context: Context, private val activate: (TvFocus) -> Unit) : LinearLayout(context) {
    private val keys = mutableListOf<TvKeyView>()
    var keyTextSizeSp = 22f
        set(value) {
            field = value
            keys.forEach { it.textSize = if (it.focusId.itemId == "caps") value - 2f else value }
        }
    init { orientation = VERTICAL }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** Renders weighted keys with inset spacers matching [com.osfans.trime.ime.tv.focus.TvFocusModel]. */
    fun render(
        rows: List<List<TvKey>>,
        columns: Int = rows.maxOf { row -> row.sumOf { it.width.toDouble() }.roundToInt() },
        capsActive: Boolean = false,
    ) {
        removeAllViews()
        keys.clear()
        rows.forEach { row ->
            val strip = LinearLayout(context).apply { weightSum = columns.toFloat() }
            val totalWidth = row.sumOf { it.width.toDouble() }.toFloat()
            val startsWithCaps = row.firstOrNull()?.id == "caps"
            val leftInset = if (startsWithCaps) 0f else (columns - totalWidth) / 2f
            val rightInset = if (startsWithCaps) columns - totalWidth else (columns - totalWidth) / 2f
            if (leftInset > 0f) strip.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, leftInset))
            row.forEach { key ->
                val role = when {
                    key.id == "caps" -> if (capsActive) TvKeyRole.ActiveFunction else TvKeyRole.Function
                    key.id.length == 1 && key.id[0] in '0'..'9' -> TvKeyRole.Number
                    else -> TvKeyRole.Letter
                }
                val size = if (key.id == "caps") keyTextSizeSp - 2f else keyTextSizeSp
                val view = TvKeyView(context, TvFocus(TvZone.KEYS, key.id), key.label, size, role)
                view.setOnClickListener { activate(view.focusId) }
                keys.add(view)
                strip.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, key.width).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            if (rightInset > 0f) strip.addView(View(context), LayoutParams(0, LayoutParams.MATCH_PARENT, rightInset))
            addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }
    fun highlight(focus: TvFocus, previewIds: Set<String> = emptySet()) {
        keys.forEach { it.highlight(it.focusId == focus, it.focusId.itemId in previewIds) }
    }
}
