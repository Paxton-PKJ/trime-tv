// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.ime.tv.PhoneInputState

/** Lives inside the IME window, so scanning never steals the host editor's focus. */
class PhoneInputPanel(context: Context, toggle: () -> Unit) : LinearLayout(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private var displayedUrl: String? = null
    private var wasOpen = false
    private val button = Button(context).apply {
        text = "手机输入"
        textSize = 18f
        isAllCaps = false
        setTextColor(TvPalette.text)
        stateListAnimator = null
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(TvPalette.function) }
        setOnClickListener { toggle() }
    }
    private val qr = ImageView(context).apply {
        contentDescription = "手机输入配对二维码"
        scaleType = ImageView.ScaleType.CENTER
        setBackgroundColor(Color.WHITE)
    }
    private val status = TextView(context).apply {
        textSize = 17f
        setTextColor(TvPalette.text)
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }
    private val details = LinearLayout(context).apply {
        orientation = HORIZONTAL
        setPadding(dp(16), dp(8), dp(16), dp(12))
        addView(qr, LayoutParams(dp(188), dp(188)))
        addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        visibility = GONE
    }
    init {
        id = generateViewId()
        orientation = VERTICAL
        setBackgroundColor(TvPalette.panel)
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(details, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    fun render(state: PhoneInputState?, allowed: Boolean) {
        visibility = if (allowed || state != null) VISIBLE else GONE
        button.text = if (state == null) "手机输入" else "结束手机输入"
        details.visibility = if (state != null || wasOpen) VISIBLE else GONE
        qr.visibility = if (state != null && !state.connected) VISIBLE else GONE
        if (state != null && !state.connected && displayedUrl != state.url) {
            val matrix = PairingQr.encode(state.url)
            val scale = (dp(188) / matrix.width).coerceAtLeast(1)
            val size = matrix.width * scale
            val pixels = IntArray(size * size) { i ->
                if (matrix[(i % size) / scale, (i / size) / scale]) Color.BLACK else Color.WHITE
            }
            val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
            bitmap.density = resources.displayMetrics.densityDpi
            qr.setImageDrawable(BitmapDrawable(resources, bitmap).apply {
                isFilterBitmap = false
                setTargetDensity(resources.displayMetrics.densityDpi)
            })
            displayedUrl = state.url
        }
        if (state == null || state.connected) {
            qr.setImageDrawable(null)
            displayedUrl = null
        }
        status.text = when {
            state == null -> "手机连接已结束。需要继续时，请重新打开并扫码。"
            state.connected -> "手机已连接\n在手机编辑后发送，文字将提交到当前输入框。\n切换输入框或隐藏键盘后连接结束。"
            else -> "等待手机连接 · 二维码 2 分钟内有效\n手机与电视连接同一局域网，扫码后在系统浏览器打开。\n也可手动输入：${state.url}\n切换输入框或隐藏键盘后需重新扫码。"
        }
        wasOpen = wasOpen || state != null
    }
}
