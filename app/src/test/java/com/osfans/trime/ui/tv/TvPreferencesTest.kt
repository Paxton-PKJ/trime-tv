package com.osfans.trime.ui.tv

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.assertions.throwables.shouldThrow
import com.osfans.trime.ui.tv.system.*
import com.osfans.trime.ime.tv.focus.TvLetterLayout
import java.io.File
import java.security.MessageDigest

class TvPreferencesTest : StringSpec({
    "font presets retain M3 sizes and reject unknown stored values" {
        TvFontPreset.Normal.keySp shouldBe 22
        TvFontPreset.Normal.candidateSp shouldBe 24
        TvFontPreset.Large.keySp shouldBe 26
        TvFontPreset.Large.candidateSp shouldBe 28
        decodeTvSettings(mapOf("font" to "99")).font shouldBe TvFontPreset.Normal
    }
    "only three heights and two font presets are accepted" {
        for (height in listOf(35, 40, 45)) for (font in TvFontPreset.entries) {
            TvSettings(heightPercent = height, font = font).heightPercent shouldBe height
        }
        shouldThrow<IllegalArgumentException> { TvSettings(heightPercent = 39) }
        decodeTvSettings(mapOf("height" to "99")).heightPercent shouldBe 40
    }
    "reset owns only TV values and removes obsolete candidate count" {
        val disk = mutableMapOf("tv/font" to "Large", "tv/candidate-count" to "9", "touch/candidate-count" to "7")
        val recovery = PersistentTvImeRecoveryStore(object : RecoveryValues {
            override fun read(key: String) = disk["recovery/$key"]
            override fun write(key: String, value: String) { disk["recovery/$key"] = value }
        })
        recovery.captureIfAbsent(ImeSnapshot("self", "system", listOf(ImeTarget("self", "TV", "app", false, true), ImeTarget("system", "System", "sys", true, true)), DeviceIdentity(29, "brand", "model"), 1))
        val baselineBytes = disk.filterKeys { it.startsWith("recovery/") }
        val userDictionary = File.createTempFile("tv-reset-user-", ".userdb").apply { writeText("用户词频 database fixture") }
        fun dictionarySha() = MessageDigest.getInstance("SHA-256").digest(userDictionary.readBytes()).toList()
        val beforeSha = dictionarySha()
        val prefs = PersistentTvPreferences(object : TvPreferenceValues {
            override fun read() = disk.filterKeys { it.startsWith("tv/") }.mapKeys { it.key.removePrefix("tv/") }
            override fun replace(settings: Map<String, String>) {
                disk.keys.filter { it.startsWith("tv/") }.forEach(disk::remove)
                settings.forEach { (key, value) -> disk["tv/$key"] = value }
            }
        })
        try {
            prefs.update(TvSettings(TvDefaultMode.Phone, 35, TvFontPreset.Large, true, TvLetterLayout.Alphabet))
            prefs.resetTvDefaults()
            prefs.settings.value shouldBe TvSettings()
            disk.containsKey("tv/candidate-count") shouldBe false
            disk.filterKeys { it.startsWith("recovery/") } shouldBe baselineBytes
            recovery.read()?.beforeSwitch?.id shouldBe "system"
            disk["touch/candidate-count"] shouldBe "7"
            dictionarySha() shouldBe beforeSha
            decodeTvSettings(disk.filterKeys { it.startsWith("tv/") }.mapKeys { it.key.removePrefix("tv/") }) shouldBe TvSettings()
        } finally { userDictionary.delete() }
    }
    "settings updates and fresh readers agree without persisting editor or pairing state" {
        var persisted = emptyMap<String, String>()
        val storage = object : TvPreferenceValues {
            override fun read() = persisted
            override fun replace(settings: Map<String, String>) { persisted = settings }
        }
        val expected = TvSettings(TvDefaultMode.Phone, 45, TvFontPreset.Large, true, TvLetterLayout.Alphabet)
        PersistentTvPreferences(storage).update(expected)
        PersistentTvPreferences(storage).settings.value shouldBe expected
        persisted.keys shouldBe setOf("mode", "height", "font", "sound", "layout")
    }
    "letter layout defaults to QWERTY and rejects unknown stored values" {
        TvSettings().layout shouldBe TvLetterLayout.Qwerty
        decodeTvSettings(mapOf("layout" to "Dvorak")).layout shouldBe TvLetterLayout.Qwerty
        decodeTvSettings(mapOf("layout" to "Alphabet")).layout shouldBe TvLetterLayout.Alphabet
    }
})
