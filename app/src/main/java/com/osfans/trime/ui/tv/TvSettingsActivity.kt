// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.R
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.focus.TvLetterLayout
import com.osfans.trime.ui.tv.system.ImeSnapshot

class TvSettingsActivity : TvPageActivity() {
    private val preferences by lazy { PersistentTvPreferences.get(this) }

    override fun onResume() {
        TrimeInputMethodService.endActiveTvInputForSettings()
        super.onResume()
    }

    override fun render(facts: ImeSnapshot) {
        body.removeAllViews()
        val settings = preferences.settings.value
        val presentation = buildSettingsPresentation(settings)
        val wide = isWideTvLayout()
        val isDefault = facts.selfId.isNotBlank() && facts.defaultId == facts.selfId

        addHeader(
            titleText = getString(R.string.tv_settings_title),
            subtitleText = "自定义遥控器键盘外观、输入习惯与系统恢复",
            statusLabel = if (isDefault) "当前默认输入法" else "未设为默认",
            statusTone = if (isDefault) TvTone.Success else TvTone.Warning,
        )
        addNoticeIfPresent()

        val leftColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Card 1: 输入与交互
        val inputCard = tvSurfaceCard(this, paddingH = 12, paddingV = 11)
        inputCard.addView(tvSectionHeader(this, "输入与交互").apply { setPadding(tvDp(2), 0, tvDp(2), tvDp(7)) })
        inputCard.addView(
            tvSettingRow(
                context = this,
                id = PRIMARY,
                iconRes = R.drawable.ic_baseline_keyboard_24,
                title = "默认输入方式",
                subtitle = "打开输入框时的首选输入方式",
                valueText = presentation.defaultModeLabel,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(PRIMARY)
                preferences.update(
                    settings.copy(
                        defaultMode = if (settings.defaultMode == TvDefaultMode.Pinyin) {
                            TvDefaultMode.Phone
                        } else {
                            TvDefaultMode.Pinyin
                        },
                    ),
                )
                refresh()
            },
            rowParams(bottomMarginDp = 6),
        )
        inputCard.addView(
            tvSettingRow(
                context = this,
                id = LAYOUT,
                iconRes = R.drawable.ic_baseline_view_comfy_24,
                title = "字母布局",
                subtitle = "切换中间 3 行字母排列方式",
                valueText = presentation.layoutLabel,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(LAYOUT)
                preferences.update(
                    settings.copy(
                        layout = if (settings.layout == TvLetterLayout.Qwerty) {
                            TvLetterLayout.Alphabet
                        } else {
                            TvLetterLayout.Qwerty
                        },
                    ),
                )
                refresh()
            },
            rowParams(bottomMarginDp = 6),
        )
        inputCard.addView(
            tvSettingRow(
                context = this,
                id = SOUND,
                iconRes = R.drawable.ic_tv_sound_24,
                title = "按键声音",
                subtitle = "遥控器确认输入时播放按键反馈音",
                toggleChecked = settings.sound,
                iconTone = if (settings.sound) TvTone.Success else TvTone.Neutral,
            ) {
                rememberFocus(SOUND)
                preferences.update(settings.copy(sound = !settings.sound))
                refresh()
            },
            rowParams(),
        )
        leftColumn.addView(inputCard, sectionParams(bottomMarginDp = 10))

        // Card 2: 外观与尺寸
        val appearanceCard = tvSurfaceCard(this, paddingH = 12, paddingV = 11)
        appearanceCard.addView(tvSectionHeader(this, "外观与尺寸").apply { setPadding(tvDp(2), 0, tvDp(2), tvDp(7)) })
        appearanceCard.addView(
            tvSettingRow(
                context = this,
                id = HEIGHT,
                iconRes = R.drawable.ic_baseline_tune_24,
                title = "键盘高度",
                subtitle = "调整键盘占电视屏幕高度比例",
                valueText = presentation.heightLabel,
                showChevron = true,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(HEIGHT)
                val heights = listOf(35, 40, 45)
                val labels = resources.getStringArray(R.array.tv_height_labels)
                val subtitles = listOf("紧凑 · 留出更多内容视野", "标准 · 均衡推荐", "舒适 · 更大按键易读")
                val options = heights.indices.map { i -> TvDialogOption(labels[i], subtitles[i]) }
                showTvDialog { onDismiss ->
                    TvDialogs.showChoiceDialog(
                        context = this,
                        title = "键盘高度",
                        subtitle = "选择最适合当前电视屏幕的键盘高度",
                        options = options,
                        selectedIndex = heights.indexOf(settings.heightPercent),
                        negativeText = "返回",
                        onSelect = { index ->
                            preferences.update(settings.copy(heightPercent = heights[index]))
                            refresh()
                        },
                        onDismiss = onDismiss,
                    )
                }
            },
            rowParams(bottomMarginDp = 6),
        )
        appearanceCard.addView(
            tvSettingRow(
                context = this,
                id = FONT,
                iconRes = R.drawable.ic_baseline_text_fields_24,
                title = "字号",
                subtitle = presentation.fontSubtitle,
                valueText = presentation.fontLabel,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(FONT)
                preferences.update(
                    settings.copy(
                        font = if (settings.font == TvFontPreset.Normal) {
                            TvFontPreset.Large
                        } else {
                            TvFontPreset.Normal
                        },
                    ),
                )
                refresh()
            },
            rowParams(),
        )
        leftColumn.addView(appearanceCard, sectionParams(bottomMarginDp = 10))

        // Card 3: 手机输入与引导
        val pairCard = tvSurfaceCard(this, paddingH = 12, paddingV = 11)
        pairCard.addView(tvSectionHeader(this, "手机输入与引导").apply { setPadding(tvDp(2), 0, tvDp(2), tvDp(7)) })
        pairCard.addView(
            tvSettingRow(
                context = this,
                id = PAIR,
                iconRes = R.drawable.ic_tv_qr_24,
                title = "配对 / 重新配对手机",
                subtitle = "打开标准测试框并生成一次性扫码二维码",
                showChevron = true,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(PAIR)
                startActivity(Intent(this, TvSetupActivity::class.java).putExtra(TvSetupActivity.EXTRA_PAIR, true))
            },
            rowParams(bottomMarginDp = 6),
        )
        pairCard.addView(
            tvSettingRow(
                context = this,
                id = GUIDE,
                iconRes = R.drawable.ic_baseline_check_circle_24,
                title = "引导 / 标准测试框",
                subtitle = "查看配置进度或测试遥控器中文输入",
                showChevron = true,
                iconTone = TvTone.Success,
            ) {
                rememberFocus(GUIDE)
                startActivity(Intent(this, TvSetupActivity::class.java))
            },
            rowParams(),
        )
        leftColumn.addView(pairCard, sectionParams())

        val rightColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Live preview card
        rightColumn.addView(tvKeyboardMiniPreview(this, presentation), sectionParams(bottomMarginDp = 10))

        // Card 4: 系统与维护
        val systemCard = tvSurfaceCard(this, paddingH = 12, paddingV = 11)
        systemCard.addView(tvSectionHeader(this, "系统与维护").apply { setPadding(tvDp(2), 0, tvDp(2), tvDp(7)) })
        systemCard.addView(
            tvSettingRow(
                context = this,
                id = RECOVERY,
                iconRes = R.drawable.ic_baseline_refresh_reversed_24,
                title = getString(R.string.tv_recovery_title),
                subtitle = recoveryRouteSummary(facts),
                showChevron = true,
                iconTone = TvTone.Warning,
            ) {
                rememberFocus(RECOVERY)
                showRecovery(gateway.snapshot())
            },
            rowParams(bottomMarginDp = 6),
        )
        systemCard.addView(
            tvSettingRow(
                context = this,
                id = DIAGNOSTICS,
                iconRes = R.drawable.ic_baseline_list_alt_24,
                title = "诊断",
                subtitle = "词库状态、系统能力与 ADB 帮助",
                showChevron = true,
                iconTone = TvTone.Neutral,
            ) {
                rememberFocus(DIAGNOSTICS)
                showDiagnostics(gateway.snapshot())
            },
            rowParams(bottomMarginDp = 6),
        )
        systemCard.addView(
            tvSettingRow(
                context = this,
                id = RESET,
                iconRes = R.drawable.ic_baseline_warning_24,
                title = "恢复 TV 默认设置",
                subtitle = "重置 5 项偏好，保留词库与恢复记录",
                showChevron = false,
                iconTone = TvTone.Error,
            ) {
                rememberFocus(RESET)
                showTvDialog { onDismiss ->
                    TvDialogs.showConfirmDialog(
                        context = this,
                        title = "恢复 TV 默认设置？",
                        message = "重置输入方式、高度、字号、字母布局和声音。保留用户词库和系统输入法恢复记录。",
                        positiveText = "恢复默认",
                        negativeText = "取消",
                        destructive = true,
                        defaultFocusNegative = true,
                        onConfirm = {
                            preferences.resetTvDefaults()
                            refresh()
                        },
                        onDismiss = onDismiss,
                    )
                }
            },
            rowParams(),
        )
        rightColumn.addView(systemCard, sectionParams())

        val columns = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        if (wide) {
            columns.addView(leftColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.56f).apply { marginEnd = tvDp(16) })
            columns.addView(rightColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.44f))
        } else {
            columns.addView(leftColumn, sectionParams(bottomMarginDp = 10))
            columns.addView(rightColumn, sectionParams())
        }
        body.addView(columns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(tvFooterHintBar(this), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        wireSettingsFocusLinks()
    }

    private fun wireSettingsFocusLinks() {
        val leftIds = listOf(PRIMARY, LAYOUT, SOUND, HEIGHT, FONT, PAIR, GUIDE)
        val rightIds = listOf(RECOVERY, DIAGNOSTICS, RESET)
        wireFocusLinks(leftIds, rightIds)
        listOf(PRIMARY, LAYOUT, SOUND).forEach { id ->
            body.findViewById<View>(id)?.nextFocusRightId = RECOVERY
        }
        listOf(HEIGHT, FONT).forEach { id ->
            body.findViewById<View>(id)?.nextFocusRightId = DIAGNOSTICS
        }
        listOf(PAIR, GUIDE).forEach { id ->
            body.findViewById<View>(id)?.nextFocusRightId = RESET
        }
        body.findViewById<View>(RECOVERY)?.nextFocusLeftId = PRIMARY
        body.findViewById<View>(DIAGNOSTICS)?.nextFocusLeftId = HEIGHT
        body.findViewById<View>(RESET)?.nextFocusLeftId = PAIR
    }

    private fun rowParams(bottomMarginDp: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        if (bottomMarginDp > 0) bottomMargin = tvDp(bottomMarginDp)
    }

    private fun sectionParams(bottomMarginDp: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        if (bottomMarginDp > 0) bottomMargin = tvDp(bottomMarginDp)
    }

    companion object {
        private const val HEIGHT = 0x4d411
        private const val FONT = 0x4d412
        private const val SOUND = 0x4d413
        private const val PAIR = 0x4d414
        private const val RESET = 0x4d415
        private const val GUIDE = 0x4d416
        private const val LAYOUT = 0x4d417
    }
}
