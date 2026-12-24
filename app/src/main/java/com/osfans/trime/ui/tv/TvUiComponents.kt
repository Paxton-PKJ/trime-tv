// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.osfans.trime.R
import kotlin.math.roundToInt

internal object TvUiPalette {
    val bgTop = Color.rgb(0x0F, 0x12, 0x18)
    val bgBottom = Color.rgb(0x16, 0x1B, 0x24)
    val card = Color.rgb(0x1A, 0x1F, 0x28)
    val cardBorder = Color.rgb(0x28, 0x30, 0x3E)
    val rowIdle = Color.rgb(0x22, 0x27, 0x32)
    val rowBorder = Color.rgb(0x2E, 0x36, 0x46)
    val inset = Color.rgb(0x13, 0x17, 0x1F)
    val insetBorder = Color.rgb(0x2A, 0x32, 0x42)

    val dialogBg = Color.rgb(0x1A, 0x1F, 0x28)
    val dialogBorder = Color.rgb(0x32, 0x3C, 0x4E)

    val textPrimary = Color.rgb(0xF2, 0xF4, 0xF7)
    val textSecondary = Color.rgb(0xA4, 0xAE, 0xBE)
    val textMuted = Color.rgb(0x7C, 0x87, 0x99)
    val sectionLabel = Color.rgb(0x86, 0x93, 0xA6)

    val accent = Color.rgb(0x3D, 0x8B, 0xFD)
    val accentBg = Color.rgb(0x1B, 0x2D, 0x48)
    val accentText = Color.rgb(0x86, 0xBB, 0xFF)
    val accentButtonPressed = Color.rgb(0x25, 0x63, 0xEB)

    val focusFill = Color.WHITE
    val focusText = Color.rgb(0x10, 0x12, 0x16)
    val focusSubtext = Color.rgb(0x4B, 0x55, 0x63)
    val focusPillBg = Color.rgb(0xE7, 0xF0, 0xFF)
    val focusPillText = Color.rgb(0x1D, 0x5F, 0xD6)

    val successDot = Color.rgb(0x22, 0xC5, 0x5E)
    val successBg = Color.rgb(0x14, 0x33, 0x24)
    val successText = Color.rgb(0x7C, 0xE8, 0xAE)

    val warningDot = Color.rgb(0xF5, 0x9E, 0x0B)
    val warningBg = Color.rgb(0x33, 0x26, 0x14)
    val warningText = Color.rgb(0xFC, 0xD3, 0x4D)

    val errorDot = Color.rgb(0xEF, 0x44, 0x44)
    val errorBg = Color.rgb(0x38, 0x19, 0x1D)
    val errorText = Color.rgb(0xFC, 0xA5, 0xA5)

    val neutralPillBg = Color.rgb(0x2A, 0x31, 0x3E)
    val switchTrackOff = Color.rgb(0x39, 0x41, 0x50)
    val keycapBg = Color.rgb(0x23, 0x29, 0x34)
    val keycapBorder = Color.rgb(0x39, 0x43, 0x54)
}

enum class TvTone { Neutral, Accent, Success, Warning, Error }

internal enum class TvButtonStyle { Primary, Secondary, Destructive }

internal data class TvToneColors(
    val dot: Int,
    val bg: Int,
    val text: Int,
    val border: Int,
)

internal fun tvToneColors(tone: TvTone): TvToneColors = when (tone) {
    TvTone.Neutral -> TvToneColors(
        TvUiPalette.textMuted,
        TvUiPalette.neutralPillBg,
        TvUiPalette.textSecondary,
        TvUiPalette.rowBorder,
    )
    TvTone.Accent -> TvToneColors(
        TvUiPalette.accent,
        TvUiPalette.accentBg,
        TvUiPalette.accentText,
        Color.argb(0x77, 0x3D, 0x8B, 0xFD),
    )
    TvTone.Success -> TvToneColors(
        TvUiPalette.successDot,
        TvUiPalette.successBg,
        TvUiPalette.successText,
        Color.argb(0x66, 0x22, 0xC5, 0x5E),
    )
    TvTone.Warning -> TvToneColors(
        TvUiPalette.warningDot,
        TvUiPalette.warningBg,
        TvUiPalette.warningText,
        Color.argb(0x77, 0xF5, 0x9E, 0x0B),
    )
    TvTone.Error -> TvToneColors(
        TvUiPalette.errorDot,
        TvUiPalette.errorBg,
        TvUiPalette.errorText,
        Color.argb(0x88, 0xEF, 0x44, 0x44),
    )
}

internal fun Context.tvDp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.tvDpF(value: Float): Float = value * resources.displayMetrics.density

internal fun tvRoundedRect(
    fill: Int,
    radiusPx: Float,
    strokeWidthPx: Int = 0,
    strokeColor: Int = Color.TRANSPARENT,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radiusPx
    setColor(fill)
    if (strokeWidthPx > 0 && strokeColor != Color.TRANSPARENT) {
        setStroke(strokeWidthPx, strokeColor)
    }
}

internal fun tvCanvasBackground(): GradientDrawable = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM,
    intArrayOf(TvUiPalette.bgTop, TvUiPalette.bgBottom),
)

internal fun tvMediumTypeface(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

internal fun findFirstFocusable(view: View): View? {
    if (view.isFocusable && view.visibility == View.VISIBLE) return view
    if (view is ViewGroup && view.visibility == View.VISIBLE) {
        for (i in 0 until view.childCount) {
            findFirstFocusable(view.getChildAt(i))?.let { return it }
        }
    }
    return null
}

internal fun disableSystemFocusHighlight(view: View) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        view.defaultFocusHighlightEnabled = false
    }
}

internal fun animateTvFocus(view: View, hasFocus: Boolean, scale: Float = 1.015f) {
    view.animate().cancel()
    val targetScale = if (hasFocus) scale else 1f
    view.animate()
        .scaleX(targetScale)
        .scaleY(targetScale)
        .setDuration(120L)
        .start()
    view.elevation = if (hasFocus) view.context.tvDpF(6f) else 0f
}

internal fun tvSurfaceCard(
    context: Context,
    paddingH: Int = 18,
    paddingV: Int = 16,
    bgColor: Int = TvUiPalette.card,
    borderColor: Int = TvUiPalette.cardBorder,
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    clipToPadding = false
    background = tvRoundedRect(
        bgColor,
        context.tvDpF(16f),
        context.tvDp(1).coerceAtLeast(1),
        borderColor,
    )
    setPadding(context.tvDp(paddingH), context.tvDp(paddingV), context.tvDp(paddingH), context.tvDp(paddingV))
}

internal fun tvStatusPill(
    context: Context,
    text: String,
    tone: TvTone,
    showDot: Boolean = true,
): LinearLayout {
    val palette = tvToneColors(tone)
    return LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = tvRoundedRect(palette.bg, context.tvDpF(999f), context.tvDp(1), palette.border)
        setPadding(context.tvDp(10), context.tvDp(4), context.tvDp(10), context.tvDp(4))
        if (showDot) {
            addView(
                View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(palette.dot)
                    }
                },
                LinearLayout.LayoutParams(context.tvDp(7), context.tvDp(7)).apply {
                    marginEnd = context.tvDp(6)
                },
            )
        }
        addView(
            TextView(context).apply {
                this.text = text
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.text)
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            },
        )
    }
}

internal fun tvNoticeBanner(
    context: Context,
    text: String,
    tone: TvTone,
    title: String? = null,
    @DrawableRes iconRes: Int? = null,
): LinearLayout {
    val palette = tvToneColors(tone)
    return LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        background = tvRoundedRect(palette.bg, context.tvDpF(12f), context.tvDp(1), palette.border)
        addView(
            View(context).apply {
                background = tvRoundedRect(palette.dot, context.tvDpF(2f))
            },
            LinearLayout.LayoutParams(context.tvDp(4), ViewGroup.LayoutParams.MATCH_PARENT),
        )
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.tvDp(14), context.tvDp(11), context.tvDp(14), context.tvDp(11))
            if (iconRes != null) {
                addView(
                    ImageView(context).apply {
                        setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
                        setColorFilter(palette.dot, PorterDuff.Mode.SRC_IN)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(context.tvDp(20), context.tvDp(20)).apply {
                        marginEnd = context.tvDp(10)
                    },
                )
            }
            val textStack = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                if (!title.isNullOrBlank()) {
                    addView(
                        TextView(context).apply {
                            this.text = title
                            textSize = 14f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(palette.text)
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = context.tvDp(3) },
                    )
                }
                addView(
                    TextView(context).apply {
                        this.text = text
                        textSize = 13.5f
                        setTextColor(TvUiPalette.textPrimary)
                        setLineSpacing(context.tvDpF(2f), 1.0f)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            addView(textStack, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}

internal fun tvSectionHeader(context: Context, title: String): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    setPadding(context.tvDp(2), 0, context.tvDp(2), context.tvDp(10))
    addView(
        View(context).apply {
            background = tvRoundedRect(TvUiPalette.accent, context.tvDpF(2f))
        },
        LinearLayout.LayoutParams(context.tvDp(3), context.tvDp(13)).apply {
            marginEnd = context.tvDp(8)
        },
    )
    addView(
        TextView(context).apply {
            text = title
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(TvUiPalette.sectionLabel)
            setSingleLine(true)
        },
    )
}

private data class StepBadgeStyle(
    val bg: Int,
    val border: Int,
    val textColor: Int,
    val symbol: String,
)

internal fun tvStepperBar(
    context: Context,
    items: List<TvStepperItem>,
    compact: Boolean,
): LinearLayout {
    val container = tvSurfaceCard(context, paddingH = if (compact) 12 else 18, paddingV = if (compact) 10 else 12)
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    items.forEachIndexed { index, item ->
        val badgeSize = context.tvDp(if (compact) 24 else 28)
        val badge = when (item.status) {
            TvStepStatus.Completed -> StepBadgeStyle(TvUiPalette.successDot, TvUiPalette.successDot, TvUiPalette.focusText, "✓")
            TvStepStatus.Active -> StepBadgeStyle(TvUiPalette.accent, TvUiPalette.accent, Color.WHITE, item.number.toString())
            TvStepStatus.Warning -> StepBadgeStyle(TvUiPalette.warningDot, TvUiPalette.warningDot, TvUiPalette.focusText, "!")
            TvStepStatus.Error -> StepBadgeStyle(TvUiPalette.errorDot, TvUiPalette.errorDot, Color.WHITE, "!")
            TvStepStatus.Pending -> StepBadgeStyle(TvUiPalette.inset, TvUiPalette.rowBorder, TvUiPalette.textMuted, item.number.toString())
        }
        val titleColor = when (item.status) {
            TvStepStatus.Active, TvStepStatus.Completed -> TvUiPalette.textPrimary
            TvStepStatus.Error -> TvUiPalette.errorText
            TvStepStatus.Warning -> TvUiPalette.warningText
            TvStepStatus.Pending -> TvUiPalette.textMuted
        }
        val detailColor = when (item.status) {
            TvStepStatus.Completed -> TvUiPalette.successText
            TvStepStatus.Active -> TvUiPalette.accentText
            TvStepStatus.Warning -> TvUiPalette.warningText
            TvStepStatus.Error -> TvUiPalette.errorText
            TvStepStatus.Pending -> TvUiPalette.textMuted
        }
        val itemView = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                TextView(context).apply {
                    text = badge.symbol
                    textSize = if (compact) 12f else 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(badge.textColor)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(badge.bg)
                        setStroke(context.tvDp(1).coerceAtLeast(1), badge.border)
                    }
                },
                LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
                    marginEnd = context.tvDp(if (compact) 6 else 10)
                },
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(context).apply {
                            text = item.title
                            textSize = if (compact) 12f else 14f
                            typeface = tvMediumTypeface()
                            setTextColor(titleColor)
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                    if (!compact) {
                        addView(
                            TextView(context).apply {
                                text = item.detail
                                textSize = 11.5f
                                setTextColor(detailColor)
                                setSingleLine(true)
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        )
                    }
                },
                if (compact) {
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                } else {
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                },
            )
        }
        row.addView(
            itemView,
            if (compact) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            },
        )
        if (index < items.lastIndex) {
            val connectorColor = if (item.status == TvStepStatus.Completed) TvUiPalette.successDot else TvUiPalette.rowBorder
            row.addView(
                View(context).apply {
                    background = tvRoundedRect(connectorColor, context.tvDpF(2f))
                },
                if (compact) {
                    LinearLayout.LayoutParams(context.tvDp(10), context.tvDp(2)).apply {
                        marginStart = context.tvDp(4)
                        marginEnd = context.tvDp(4)
                    }
                } else {
                    LinearLayout.LayoutParams(0, context.tvDp(2), 1f).apply {
                        marginStart = context.tvDp(12)
                        marginEnd = context.tvDp(12)
                    }
                },
            )
        }
    }
    container.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    return container
}

internal fun tvActionButton(
    context: Context,
    id: Int = View.NO_ID,
    label: String,
    @DrawableRes iconRes: Int? = null,
    style: TvButtonStyle = TvButtonStyle.Secondary,
    onClick: () -> Unit,
): LinearLayout {
    val radius = context.tvDpF(12f)
    val idleBg = when (style) {
        TvButtonStyle.Primary -> TvUiPalette.accent
        TvButtonStyle.Secondary -> TvUiPalette.rowIdle
        TvButtonStyle.Destructive -> TvUiPalette.errorBg
    }
    val idleBorder = when (style) {
        TvButtonStyle.Primary -> Color.argb(0x99, 0x86, 0xBB, 0xFF)
        TvButtonStyle.Secondary -> TvUiPalette.rowBorder
        TvButtonStyle.Destructive -> Color.argb(0x88, 0xEF, 0x44, 0x44)
    }
    val idleText = when (style) {
        TvButtonStyle.Primary -> Color.WHITE
        TvButtonStyle.Secondary -> TvUiPalette.textPrimary
        TvButtonStyle.Destructive -> TvUiPalette.errorText
    }
    val focusRing = if (style == TvButtonStyle.Destructive) TvUiPalette.errorDot else TvUiPalette.accent
    val strokeIdle = context.tvDp(1).coerceAtLeast(1)
    val strokeFocus = context.tvDpF(2.5f).roundToInt().coerceAtLeast(2)

    val iconView = iconRes?.let {
        ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, it)?.mutate())
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    val labelView = TextView(context).apply {
        text = label
        textSize = 15.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }
    return LinearLayout(context).apply {
        if (id != View.NO_ID) this.id = id
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        disableSystemFocusHighlight(this)
        minimumHeight = context.tvDp(50)
        setPadding(context.tvDp(18), context.tvDp(10), context.tvDp(18), context.tvDp(10))
        if (iconView != null) {
            addView(
                iconView,
                LinearLayout.LayoutParams(context.tvDp(20), context.tvDp(20)).apply {
                    marginEnd = context.tvDp(8)
                },
            )
        }
        addView(labelView)
        fun applyState(focused: Boolean, animate: Boolean) {
            background = if (focused) {
                tvRoundedRect(TvUiPalette.focusFill, radius, strokeFocus, focusRing)
            } else {
                tvRoundedRect(idleBg, radius, strokeIdle, idleBorder)
            }
            val fg = if (focused) TvUiPalette.focusText else idleText
            labelView.setTextColor(fg)
            iconView?.setColorFilter(fg, PorterDuff.Mode.SRC_IN)
            if (animate) animateTvFocus(this, focused, scale = 1.02f)
        }
        applyState(false, animate = false)
        setOnFocusChangeListener { _, hasFocus -> applyState(hasFocus, animate = true) }
        setOnClickListener { onClick() }
    }
}

internal fun tvSettingRow(
    context: Context,
    id: Int = View.NO_ID,
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String? = null,
    valueText: String? = null,
    toggleChecked: Boolean? = null,
    showChevron: Boolean = false,
    iconTone: TvTone = TvTone.Accent,
    onClick: () -> Unit,
): LinearLayout {
    val palette = tvToneColors(iconTone)
    val radius = context.tvDpF(14f)
    val strokeIdle = context.tvDp(1).coerceAtLeast(1)
    val strokeFocus = context.tvDpF(2.5f).roundToInt().coerceAtLeast(2)

    val iconBox = FrameLayout(context).apply {
        addView(
            ImageView(context).apply {
                setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                tag = "icon"
            },
            FrameLayout.LayoutParams(context.tvDp(19), context.tvDp(19), Gravity.CENTER),
        )
    }
    val iconView = iconBox.findViewWithTag<ImageView>("icon")

    val titleView = TextView(context).apply {
        text = title
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }
    val subtitleView = subtitle?.takeIf { it.isNotBlank() }?.let {
        TextView(context).apply {
            text = it
            textSize = 11.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(context.tvDpF(1.5f), 1.0f)
        }
    }
    val valuePill = valueText?.takeIf { it.isNotBlank() && toggleChecked == null }?.let {
        TextView(context).apply {
            text = it
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine(true)
            setPadding(context.tvDp(10), context.tvDp(4), context.tvDp(10), context.tvDp(4))
        }
    }
    val switchLabel = toggleChecked?.let { checked ->
        TextView(context).apply {
            text = if (checked) "开" else "关"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine(true)
        }
    }
    val switchThumb = toggleChecked?.let {
        View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
    }
    val switchTrack = toggleChecked?.let { checked ->
        FrameLayout(context).apply {
            setPadding(context.tvDp(3), context.tvDp(3), context.tvDp(3), context.tvDp(3))
            addView(
                switchThumb,
                FrameLayout.LayoutParams(
                    context.tvDp(16),
                    context.tvDp(16),
                    Gravity.CENTER_VERTICAL or if (checked) Gravity.END else Gravity.START,
                ),
            )
        }
    }
    val chevronView = if (showChevron) {
        TextView(context).apply {
            text = "›"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
        }
    } else {
        null
    }

    val focusRing = if (iconTone == TvTone.Error) TvUiPalette.errorDot else TvUiPalette.accent

    return LinearLayout(context).apply {
        if (id != View.NO_ID) this.id = id
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        disableSystemFocusHighlight(this)
        minimumHeight = context.tvDp(52)
        setPadding(context.tvDp(12), context.tvDp(8), context.tvDp(12), context.tvDp(8))

        addView(
            iconBox,
            LinearLayout.LayoutParams(context.tvDp(32), context.tvDp(32)).apply {
                marginEnd = context.tvDp(11)
            },
        )
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleView)
                if (subtitleView != null) {
                    addView(
                        subtitleView,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = context.tvDp(2) },
                    )
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.tvDp(10)
            },
        )
        if (valuePill != null) {
            addView(
                valuePill,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        if (switchLabel != null && switchTrack != null) {
            addView(
                switchLabel,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = context.tvDp(8) },
            )
            addView(
                switchTrack,
                LinearLayout.LayoutParams(context.tvDp(42), context.tvDp(22)),
            )
        }
        if (chevronView != null) {
            addView(
                chevronView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = context.tvDp(8) },
            )
        }

        fun applyState(focused: Boolean, animate: Boolean) {
            background = if (focused) {
                tvRoundedRect(TvUiPalette.focusFill, radius, strokeFocus, focusRing)
            } else {
                tvRoundedRect(TvUiPalette.rowIdle, radius, strokeIdle, TvUiPalette.rowBorder)
            }
            if (focused) {
                iconBox.background = tvRoundedRect(
                    if (iconTone == TvTone.Error) Color.rgb(0xFE, 0xE2, 0xE2) else TvUiPalette.focusPillBg,
                    context.tvDpF(10f),
                )
                iconView.setColorFilter(
                    if (iconTone == TvTone.Error) TvUiPalette.errorDot else TvUiPalette.focusPillText,
                    PorterDuff.Mode.SRC_IN,
                )
                titleView.setTextColor(TvUiPalette.focusText)
                subtitleView?.setTextColor(TvUiPalette.focusSubtext)
                valuePill?.background = tvRoundedRect(TvUiPalette.focusPillBg, context.tvDpF(999f))
                valuePill?.setTextColor(TvUiPalette.focusPillText)
                switchLabel?.setTextColor(if (toggleChecked == true) TvUiPalette.focusPillText else TvUiPalette.focusSubtext)
                switchTrack?.background = tvRoundedRect(
                    if (toggleChecked == true) TvUiPalette.accent else Color.rgb(0xCB, 0xD5, 0xE1),
                    context.tvDpF(999f),
                )
                chevronView?.setTextColor(TvUiPalette.focusPillText)
            } else {
                iconBox.background = tvRoundedRect(palette.bg, context.tvDpF(10f))
                iconView.setColorFilter(
                    if (iconTone == TvTone.Neutral) TvUiPalette.textSecondary else palette.text,
                    PorterDuff.Mode.SRC_IN,
                )
                titleView.setTextColor(if (iconTone == TvTone.Error) TvUiPalette.errorText else TvUiPalette.textPrimary)
                subtitleView?.setTextColor(TvUiPalette.textSecondary)
                valuePill?.background = tvRoundedRect(TvUiPalette.accentBg, context.tvDpF(999f))
                valuePill?.setTextColor(TvUiPalette.accentText)
                switchLabel?.setTextColor(if (toggleChecked == true) TvUiPalette.accentText else TvUiPalette.textMuted)
                switchTrack?.background = tvRoundedRect(
                    if (toggleChecked == true) TvUiPalette.accent else TvUiPalette.switchTrackOff,
                    context.tvDpF(999f),
                )
                chevronView?.setTextColor(TvUiPalette.textMuted)
            }
            if (animate) animateTvFocus(this, focused, scale = 1.015f)
        }
        applyState(false, animate = false)
        setOnFocusChangeListener { _, hasFocus -> applyState(hasFocus, animate = true) }
        setOnClickListener { onClick() }
    }
}

internal fun tvKeyboardMiniPreview(
    context: Context,
    presentation: TvSettingsPresentation,
): LinearLayout {
    val card = tvSurfaceCard(context, paddingH = 16, paddingV = 14)
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(
            tvSectionHeader(context, "实时预览").apply { setPadding(0, 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(
            tvStatusPill(
                context,
                "${presentation.heightLabel} · ${presentation.fontLabel}",
                TvTone.Accent,
                showDot = false,
            ),
        )
    }
    card.addView(
        header,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.tvDp(10)
        },
    )

    val screenHeight = context.tvDp(156)
    val overlayHeight = (screenHeight * presentation.previewHeightFraction).roundToInt().coerceIn(context.tvDp(54), context.tvDp(88))
    val screen = FrameLayout(context).apply {
        background = tvRoundedRect(TvUiPalette.inset, context.tvDpF(12f), context.tvDp(1).coerceAtLeast(1), TvUiPalette.insetBorder)
        clipToPadding = true
    }

    // Subtle simulated TV search bar near the top of the miniature screen.
    val mockEditor = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = tvRoundedRect(Color.rgb(0x1E, 0x25, 0x32), context.tvDpF(7f), context.tvDp(1), Color.rgb(0x31, 0x3C, 0x4E))
        setPadding(context.tvDp(10), context.tvDp(5), context.tvDp(10), context.tvDp(5))
        addView(
            TextView(context).apply {
                text = "搜索想看的内容"
                textSize = 10.5f
                setTextColor(TvUiPalette.textMuted)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(
            View(context).apply {
                background = tvRoundedRect(TvUiPalette.accent, context.tvDpF(1f))
            },
            LinearLayout.LayoutParams(context.tvDp(2), context.tvDp(12)),
        )
    }
    screen.addView(
        mockEditor,
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            setMargins(context.tvDp(12), context.tvDp(12), context.tvDp(12), 0)
        },
    )

    val keyPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        background = tvRoundedRect(Color.rgb(0x17, 0x19, 0x1D), context.tvDpF(9f), context.tvDp(1), Color.rgb(0x2D, 0x35, 0x43))
        setPadding(context.tvDp(7), context.tvDp(4), context.tvDp(7), context.tvDp(4))
    }

    if (presentation.isPhoneDefault) {
        val qrRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val qrTile = FrameLayout(context).apply {
                background = tvRoundedRect(Color.WHITE, context.tvDpF(4f))
                setPadding(context.tvDp(4), context.tvDp(4), context.tvDp(4), context.tvDp(4))
                addView(
                    ImageView(context).apply {
                        setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_tv_qr_24)?.mutate())
                        setColorFilter(TvUiPalette.focusText, PorterDuff.Mode.SRC_IN)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
            val qrSide = (overlayHeight - context.tvDp(16)).coerceIn(context.tvDp(32), context.tvDp(52))
            addView(qrTile, LinearLayout.LayoutParams(qrSide, qrSide).apply { marginEnd = context.tvDp(10) })
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(context).apply {
                            text = "手机扫码输入优先"
                            textSize = if (presentation.isLargeFont) 12.5f else 11f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(TvUiPalette.textPrimary)
                            setSingleLine(true)
                        },
                    )
                    addView(
                        TextView(context).apply {
                            text = "打开输入框时展示局域网二维码"
                            textSize = 9.5f
                            setTextColor(TvUiPalette.textSecondary)
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        keyPanel.addView(qrRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    } else {
        val candidateRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            listOf("你好", "输入", "电视", "搜索").forEachIndexed { idx, word ->
                addView(
                    TextView(context).apply {
                        text = word
                        textSize = if (presentation.isLargeFont) 10f else 8.5f
                        typeface = if (idx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        setTextColor(if (idx == 0) TvUiPalette.accentText else TvUiPalette.textSecondary)
                        setSingleLine(true)
                        setPadding(context.tvDp(4), 0, context.tvDp(4), 0)
                    },
                )
            }
        }
        keyPanel.addView(
            candidateRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.tvDp(2)
            },
        )
        val keySize = if (presentation.isLargeFont) 9.5f else 8f
        fun buildKeyStrip(keys: List<String>, trailingAction: Boolean): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            keys.forEachIndexed { i, k ->
                val focusedKey = !trailingAction && i == 2
                addView(
                    TextView(context).apply {
                        text = k
                        textSize = keySize
                        typeface = if (focusedKey) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTextColor(if (focusedKey) TvUiPalette.focusText else TvUiPalette.textPrimary)
                        background = if (focusedKey) {
                            tvRoundedRect(Color.WHITE, context.tvDpF(3f), context.tvDp(1), TvUiPalette.accent)
                        } else {
                            tvRoundedRect(Color.rgb(0x2B, 0x2F, 0x36), context.tvDpF(3f))
                        }
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(context.tvDp(1), context.tvDp(1), context.tvDp(1), context.tvDp(1))
                    },
                )
            }
            addView(
                TextView(context).apply {
                    text = if (trailingAction) "搜索" else "退格"
                    textSize = keySize - 0.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(if (trailingAction) Color.WHITE else TvUiPalette.textSecondary)
                    background = tvRoundedRect(
                        if (trailingAction) TvUiPalette.accent else Color.rgb(0x22, 0x25, 0x2B),
                        context.tvDpF(3f),
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.8f).apply {
                    setMargins(context.tvDp(1), context.tvDp(1), context.tvDp(1), context.tvDp(1))
                },
            )
        }
        keyPanel.addView(buildKeyStrip(presentation.previewRow1Keys, false), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        keyPanel.addView(buildKeyStrip(presentation.previewRow2Keys, true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    screen.addView(
        keyPanel,
        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, overlayHeight, Gravity.BOTTOM).apply {
            setMargins(context.tvDp(6), 0, context.tvDp(6), context.tvDp(6))
        },
    )
    card.addView(screen, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, screenHeight))
    card.addView(
        TextView(context).apply {
            text = presentation.previewSummary
            textSize = 11.5f
            setTextColor(TvUiPalette.textSecondary)
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.tvDp(9)
        },
    )
    return card
}

internal fun tvFooterHintBar(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
    setPadding(0, context.tvDp(10), 0, context.tvDp(4))
    val hints = listOf("方向键" to "移动焦点", "确认键" to "选择/切换", "返回键" to "返回")
    hints.forEachIndexed { index, (key, action) ->
        addView(
            TextView(context).apply {
                text = key
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TvUiPalette.textPrimary)
                background = tvRoundedRect(
                    TvUiPalette.keycapBg,
                    context.tvDpF(6f),
                    context.tvDp(1).coerceAtLeast(1),
                    TvUiPalette.keycapBorder,
                )
                setPadding(context.tvDp(8), context.tvDp(3), context.tvDp(8), context.tvDp(3))
            },
        )
        addView(
            TextView(context).apply {
                text = action
                textSize = 12f
                setTextColor(TvUiPalette.textMuted)
                setPadding(context.tvDp(6), 0, context.tvDp(if (index < hints.lastIndex) 18 else 0), 0)
            },
        )
    }
}

internal data class TvDialogOption(val label: String, val subtitle: String? = null)

internal object TvDialogs {
    private fun createShell(context: Context, onDismiss: () -> Unit): Pair<Dialog, LinearLayout> {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener { onDismiss() }
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            background = tvRoundedRect(
                TvUiPalette.dialogBg,
                context.tvDpF(20f),
                context.tvDpF(1.5f).roundToInt().coerceAtLeast(1),
                TvUiPalette.dialogBorder,
            )
            setPadding(context.tvDp(22), context.tvDp(18), context.tvDp(22), context.tvDp(18))
        }
        dialog.setContentView(panel)
        return dialog to panel
    }

    private fun present(dialog: Dialog, context: Context, maxWidthDp: Int, initialFocus: View?) {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.72f)
        }
        dialog.show()
        val widthPx = minOf(
            context.resources.displayMetrics.widthPixels - context.tvDp(64),
            context.tvDp(maxWidthDp),
        ).coerceAtLeast(context.tvDp(280))
        dialog.window?.setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        initialFocus?.post { initialFocus.requestFocus() }
    }

    fun showChoiceDialog(
        context: Context,
        title: String,
        subtitle: String? = null,
        options: List<TvDialogOption>,
        selectedIndex: Int = -1,
        negativeText: String = "返回",
        onSelect: (Int) -> Unit,
        onDismiss: () -> Unit = {},
    ): Dialog {
        val (dialog, panel) = createShell(context, onDismiss)
        panel.addView(
            TextView(context).apply {
                text = title
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TvUiPalette.textPrimary)
            },
        )
        if (!subtitle.isNullOrBlank()) {
            panel.addView(
                TextView(context).apply {
                    text = subtitle
                    textSize = 13.5f
                    setTextColor(TvUiPalette.textSecondary)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.tvDp(6)
                },
            )
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(context.tvDp(2), context.tvDp(4), context.tvDp(2), context.tvDp(4))
        }
        var initialFocus: View? = null
        val radius = context.tvDpF(12f)
        val strokeIdle = context.tvDp(1).coerceAtLeast(1)
        val strokeFocus = context.tvDpF(2.5f).roundToInt().coerceAtLeast(2)

        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            val radioDot = View(context)
            val radioOuter = FrameLayout(context).apply {
                addView(radioDot, FrameLayout.LayoutParams(context.tvDp(10), context.tvDp(10), Gravity.CENTER))
            }
            val labelView = TextView(context).apply {
                text = option.label
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            val subView = option.subtitle?.takeIf { it.isNotBlank() }?.let {
                TextView(context).apply {
                    text = it
                    textSize = 12f
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                }
            }
            val badge = if (selected) {
                TextView(context).apply {
                    text = "当前"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(context.tvDp(8), context.tvDp(3), context.tvDp(8), context.tvDp(3))
                }
            } else {
                null
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                disableSystemFocusHighlight(this)
                minimumHeight = context.tvDp(52)
                setPadding(context.tvDp(14), context.tvDp(10), context.tvDp(14), context.tvDp(10))
                addView(radioOuter, LinearLayout.LayoutParams(context.tvDp(20), context.tvDp(20)).apply { marginEnd = context.tvDp(12) })
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(labelView)
                        if (subView != null) {
                            addView(subView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.tvDp(2) })
                        }
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = context.tvDp(8) },
                )
                if (badge != null) addView(badge)

                fun applyState(focused: Boolean, animate: Boolean) {
                    background = if (focused) {
                        tvRoundedRect(TvUiPalette.focusFill, radius, strokeFocus, TvUiPalette.accent)
                    } else if (selected) {
                        tvRoundedRect(TvUiPalette.accentBg, radius, strokeIdle, Color.argb(0x88, 0x3D, 0x8B, 0xFD))
                    } else {
                        tvRoundedRect(TvUiPalette.rowIdle, radius, strokeIdle, TvUiPalette.rowBorder)
                    }
                    labelView.setTextColor(if (focused) TvUiPalette.focusText else TvUiPalette.textPrimary)
                    subView?.setTextColor(if (focused) TvUiPalette.focusSubtext else TvUiPalette.textSecondary)
                    radioOuter.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.TRANSPARENT)
                        setStroke(
                            context.tvDp(2),
                            when {
                                focused -> TvUiPalette.focusPillText
                                selected -> TvUiPalette.accent
                                else -> TvUiPalette.textMuted
                            },
                        )
                    }
                    radioDot.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(
                            when {
                                selected && focused -> TvUiPalette.focusPillText
                                selected -> TvUiPalette.accent
                                else -> Color.TRANSPARENT
                            },
                        )
                    }
                    badge?.background = tvRoundedRect(
                        if (focused) TvUiPalette.focusPillBg else TvUiPalette.neutralPillBg,
                        context.tvDpF(999f),
                    )
                    badge?.setTextColor(if (focused) TvUiPalette.focusPillText else TvUiPalette.accentText)
                    if (animate) animateTvFocus(this, focused, scale = 1.015f)
                }
                applyState(false, animate = false)
                setOnFocusChangeListener { _, hasFocus -> applyState(hasFocus, animate = true) }
                setOnClickListener {
                    dialog.dismiss()
                    onSelect(index)
                }
            }
            if (initialFocus == null && (selected || selectedIndex < 0)) initialFocus = row
            listContainer.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (index > 0) topMargin = context.tvDp(8)
                },
            )
        }
        val scroll = ScrollView(context).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            disableSystemFocusHighlight(this)
            clipChildren = false
            clipToPadding = false
            addView(listContainer)
        }
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = context.tvDp(14)
                bottomMargin = context.tvDp(16)
            },
        )
        val backButton = tvActionButton(context, label = negativeText, style = TvButtonStyle.Secondary) {
            dialog.dismiss()
        }
        panel.addView(backButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        present(dialog, context, maxWidthDp = 540, initialFocus = initialFocus ?: backButton)
        return dialog
    }

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        positiveText: String,
        negativeText: String = "返回",
        destructive: Boolean = false,
        defaultFocusNegative: Boolean = false,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit = {},
    ): Dialog {
        val (dialog, panel) = createShell(context, onDismiss)
        panel.addView(
            TextView(context).apply {
                text = title
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TvUiPalette.textPrimary)
            },
        )
        val messageScroll = ScrollView(context).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            disableSystemFocusHighlight(this)
            addView(
                TextView(context).apply {
                    text = message
                    textSize = 14.5f
                    setTextColor(TvUiPalette.textSecondary)
                    setLineSpacing(context.tvDpF(4f), 1.0f)
                },
            )
        }
        panel.addView(
            messageScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = context.tvDp(12)
                bottomMargin = context.tvDp(20)
            },
        )
        val negativeBtn = tvActionButton(context, label = negativeText, style = TvButtonStyle.Secondary) {
            dialog.dismiss()
        }
        val positiveBtn = tvActionButton(
            context,
            label = positiveText,
            style = if (destructive) TvButtonStyle.Destructive else TvButtonStyle.Primary,
        ) {
            dialog.dismiss()
            onConfirm()
        }
        val buttonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            addView(
                negativeBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.tvDp(10)
                },
            )
            addView(
                positiveBtn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        panel.addView(buttonsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        present(dialog, context, maxWidthDp = 560, initialFocus = if (defaultFocusNegative) negativeBtn else positiveBtn)
        return dialog
    }

    fun showDiagnosticsDialog(
        context: Context,
        title: String,
        summaryRows: List<Pair<String, String>>,
        capabilityRows: List<Triple<String, String, TvTone>>,
        extraDiagnostics: List<String>,
        adbHelp: String,
        onDismiss: () -> Unit = {},
    ): Dialog {
        val (dialog, panel) = createShell(context, onDismiss)
        panel.addView(
            TextView(context).apply {
                text = title
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TvUiPalette.textPrimary)
            },
        )
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tvSectionHeader(context, "运行状态").apply { setPadding(0, 0, 0, context.tvDp(5)) })
            val summaryCard = tvSurfaceCard(context, paddingH = 14, paddingV = 8, bgColor = TvUiPalette.inset, borderColor = TvUiPalette.insetBorder)
            summaryRows.forEachIndexed { idx, (key, value) ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, context.tvDp(if (idx > 0) 5 else 0), 0, 0)
                    addView(
                        TextView(context).apply {
                            text = key
                            textSize = 12.5f
                            typeface = tvMediumTypeface()
                            setTextColor(TvUiPalette.textMuted)
                        },
                        LinearLayout.LayoutParams(context.tvDp(88), ViewGroup.LayoutParams.WRAP_CONTENT),
                    )
                    addView(
                        TextView(context).apply {
                            text = value
                            textSize = 12.5f
                            setTextColor(TvUiPalette.textPrimary)
                            setLineSpacing(context.tvDpF(2f), 1.0f)
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                }
                summaryCard.addView(row)
            }
            addView(summaryCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            if (extraDiagnostics.isNotEmpty()) {
                addView(
                    tvSectionHeader(context, "系统诊断").apply {
                        setPadding(0, context.tvDp(9), 0, context.tvDp(5))
                    },
                )
                addView(
                    TextView(context).apply {
                        text = extraDiagnostics.joinToString("\n")
                        textSize = 12f
                        setTextColor(TvUiPalette.warningText)
                        background = tvRoundedRect(TvUiPalette.warningBg, context.tvDpF(10f), context.tvDp(1), tvToneColors(TvTone.Warning).border)
                        setPadding(context.tvDp(12), context.tvDp(7), context.tvDp(12), context.tvDp(7))
                        setLineSpacing(context.tvDpF(2f), 1.0f)
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }

            addView(
                tvSectionHeader(context, "设备能力记录").apply {
                    setPadding(0, context.tvDp(9), 0, context.tvDp(5))
                },
            )
            val capCard = tvSurfaceCard(context, paddingH = 14, paddingV = 8, bgColor = TvUiPalette.inset, borderColor = TvUiPalette.insetBorder)
            capabilityRows.forEachIndexed { idx, (label, detail, tone) ->
                capCard.addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, context.tvDp(if (idx > 0) 4 else 0), 0, 0)
                        addView(
                            TextView(context).apply {
                                text = label
                                textSize = 12.5f
                                setTextColor(TvUiPalette.textPrimary)
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(tvStatusPill(context, detail, tone, showDot = true))
                    },
                )
            }
            addView(capCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            addView(
                tvSectionHeader(context, "开发者手动恢复（ADB）").apply {
                    setPadding(0, context.tvDp(9), 0, context.tvDp(5))
                },
            )
            addView(
                TextView(context).apply {
                    text = adbHelp
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(TvUiPalette.textSecondary)
                    background = tvRoundedRect(TvUiPalette.inset, context.tvDpF(10f), context.tvDp(1), TvUiPalette.insetBorder)
                    setPadding(context.tvDp(12), context.tvDp(8), context.tvDp(12), context.tvDp(8))
                    setLineSpacing(context.tvDpF(2f), 1.0f)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        val scroll = ScrollView(context).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            disableSystemFocusHighlight(this)
            addView(content)
        }
        panel.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = context.tvDp(10)
                bottomMargin = context.tvDp(12)
            },
        )
        val backButton = tvActionButton(context, label = "返回", style = TvButtonStyle.Primary) {
            dialog.dismiss()
        }.apply {
            minimumHeight = context.tvDp(44)
        }
        panel.addView(backButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        present(dialog, context, maxWidthDp = 680, initialFocus = backButton)
        return dialog
    }
}

internal fun tvIndeterminateProgress(context: Context): ProgressBar = ProgressBar(
    context,
    null,
    android.R.attr.progressBarStyleHorizontal,
).apply {
    isIndeterminate = true
    indeterminateTintList = ColorStateList.valueOf(TvUiPalette.accent)
    progressBackgroundTintList = ColorStateList.valueOf(TvUiPalette.insetBorder)
}
