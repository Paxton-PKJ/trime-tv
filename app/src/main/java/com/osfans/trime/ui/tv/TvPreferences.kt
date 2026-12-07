// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.content.Context
import com.osfans.trime.ime.tv.focus.TvLetterLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class TvDefaultMode { Pinyin, Phone }
enum class TvFontPreset(val keySp: Int, val candidateSp: Int) { Normal(22, 24), Large(26, 28) }
data class TvSettings(
    val defaultMode: TvDefaultMode = TvDefaultMode.Pinyin,
    val heightPercent: Int = 40,
    val font: TvFontPreset = TvFontPreset.Normal,
    val sound: Boolean = false,
    val layout: TvLetterLayout = TvLetterLayout.Qwerty,
) { init { require(heightPercent in listOf(35, 40, 45)) } }
interface TvPreferences {
    val settings: StateFlow<TvSettings>
    fun update(value: TvSettings)
    fun resetTvDefaults()
}
interface TvPreferenceValues {
    fun read(): Map<String, String>
    fun replace(settings: Map<String, String>)
}
fun decodeTvSettings(values: Map<String, String>) = TvSettings(
    TvDefaultMode.entries.firstOrNull { it.name == values["mode"] } ?: TvDefaultMode.Pinyin,
    values["height"]?.toIntOrNull()?.takeIf { it in listOf(35, 40, 45) } ?: 40,
    TvFontPreset.entries.firstOrNull { it.name == values["font"] } ?: TvFontPreset.Normal,
    values["sound"] == "true",
    TvLetterLayout.entries.firstOrNull { it.name == values["layout"] } ?: TvLetterLayout.Qwerty,
)
class PersistentTvPreferences(private val values: TvPreferenceValues) : TvPreferences {
    private val mutableSettings = MutableStateFlow(decodeTvSettings(values.read()))
    override val settings = mutableSettings.asStateFlow()
    init { update(mutableSettings.value) } // Removes obsolete fields only inside our private namespace.
    override fun update(value: TvSettings) {
        values.replace(mapOf("mode" to value.defaultMode.name, "height" to value.heightPercent.toString(), "font" to value.font.name, "sound" to value.sound.toString(), "layout" to value.layout.name))
        mutableSettings.value = value
    }
    override fun resetTvDefaults() = update(TvSettings())
    companion object {
        @Volatile private var instance: PersistentTvPreferences? = null
        fun get(context: Context): PersistentTvPreferences = instance ?: synchronized(this) {
            instance ?: run {
                val prefs = context.applicationContext.getSharedPreferences("tv_settings", Context.MODE_PRIVATE)
                PersistentTvPreferences(object : TvPreferenceValues {
                    override fun read() = prefs.all.mapValues { it.value.toString() }
                    override fun replace(settings: Map<String, String>) {
                        prefs.edit().clear().apply { settings.forEach { (key, value) -> putString(key, value) } }.apply()
                    }
                }).also { instance = it }
            }
        }
    }
}
