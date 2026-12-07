// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.app.AlertDialog
import android.content.Intent
import com.osfans.trime.ui.tv.system.ImeSnapshot
import com.osfans.trime.R
import com.osfans.trime.ime.tv.focus.TvLetterLayout

class TvSettingsActivity : TvPageActivity() {
    private val preferences by lazy { PersistentTvPreferences.get(this) }
    override fun onResume() {
        com.osfans.trime.ime.core.TrimeInputMethodService.endActiveTvInputForSettings()
        super.onResume()
    }
    override fun render(facts: ImeSnapshot) {
        body.removeAllViews()
        title(getString(R.string.tv_settings_title))
        val settings = preferences.settings.value
        button(PRIMARY, "默认输入方式：${if (settings.defaultMode == TvDefaultMode.Pinyin) "拼音" else "手机"}") {
            preferences.update(settings.copy(defaultMode = if (settings.defaultMode == TvDefaultMode.Pinyin) TvDefaultMode.Phone else TvDefaultMode.Pinyin)); refresh()
        }
        button(0x4d411, "键盘高度：${settings.heightPercent}%") {
            AlertDialog.Builder(this).setTitle("键盘高度").setSingleChoiceItems(resources.getStringArray(R.array.tv_height_labels), listOf(35, 40, 45).indexOf(settings.heightPercent)) { dialog, index ->
                preferences.update(settings.copy(heightPercent = listOf(35, 40, 45)[index])); dialog.dismiss(); refresh()
            }.setNegativeButton("返回", null).show()
        }
        button(0x4d412, "字号：${if (settings.font == TvFontPreset.Normal) "标准" else "大字"}") {
            preferences.update(settings.copy(font = if (settings.font == TvFontPreset.Normal) TvFontPreset.Large else TvFontPreset.Normal)); refresh()
        }
        button(0x4d417, "字母布局：${if (settings.layout == TvLetterLayout.Qwerty) "26 键（QWERTY）" else "顺序（ABC）"}") {
            preferences.update(settings.copy(layout = if (settings.layout == TvLetterLayout.Qwerty) TvLetterLayout.Alphabet else TvLetterLayout.Qwerty)); refresh()
        }
        button(0x4d413, "按键声音：${if (settings.sound) "开" else "关"}") { preferences.update(settings.copy(sound = !settings.sound)); refresh() }
        button(0x4d414, "配对 / 重新配对手机") {
            startActivity(Intent(this, TvSetupActivity::class.java).putExtra(TvSetupActivity.EXTRA_PAIR, true))
        }
        button(0x4d415, "恢复 TV 默认设置") {
            AlertDialog.Builder(this).setTitle("恢复 TV 默认设置？").setMessage("重置输入方式、高度、字号、字母布局和声音。保留用户词库和系统输入法恢复记录。")
                .setPositiveButton("恢复默认") { _, _ -> preferences.resetTvDefaults(); refresh() }.setNegativeButton("取消", null).show()
        }
        button(0x4d416, "引导 / 标准测试框") { startActivity(Intent(this, TvSetupActivity::class.java)) }
        commonActions(facts, true)
    }
}
