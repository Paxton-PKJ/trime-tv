// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.content.Context
import android.graphics.Color
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.ime.tv.PhoneInputState

/** Small M1 entry and manual address, inside the IME so the host editor keeps focus. */
class PhoneInputPanel(context: Context, toggle: () -> Unit) : LinearLayout(context) {
    private val button = Button(context).apply {
        text = "手机输入"
        textSize = 18f
        setOnClickListener { toggle() }
    }
    private val status = TextView(context).apply {
        textSize = 17f
        setTextColor(Color.WHITE)
        setPadding(16, 8, 16, 8)
        visibility = GONE
    }
    init {
        id = generateViewId()
        orientation = VERTICAL
        setBackgroundColor(Color.rgb(28, 35, 46))
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    fun render(state: PhoneInputState?, allowed: Boolean) {
        visibility = if (allowed || state != null) VISIBLE else GONE
        button.text = if (state == null) "手机输入" else "结束手机输入"
        status.visibility = if (state == null) GONE else VISIBLE
        status.text = state?.let {
            (if (it.connected) "手机已连接，文字将提交到当前输入框。\n" else "同一局域网的手机浏览器打开（2 分钟内配对）：\n") +
                it.url + "\n切换输入框或隐藏键盘后连接结束。"
        }
    }
}
