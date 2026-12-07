// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import io.kotest.core.spec.style.StringSpec
import org.junit.Assert.assertEquals

class TvPreeditCursorTest : StringSpec({
    "empty preedit returns empty string" {
        assertEquals("", TvInputView.formatPreeditWithCursor("", 0))
        assertEquals("", TvInputView.formatPreeditWithCursor("", 5))
    }

    "ascii and spaced preedit place cursor at byte boundaries" {
        assertEquals("▏ni hao", TvInputView.formatPreeditWithCursor("ni hao", 0))
        assertEquals("ni ▏hao", TvInputView.formatPreeditWithCursor("ni hao", 3))
        assertEquals("ni ha▏o", TvInputView.formatPreeditWithCursor("ni hao", 5))
        assertEquals("ni hao▏", TvInputView.formatPreeditWithCursor("ni hao", 6))
        assertEquals("ni hao▏", TvInputView.formatPreeditWithCursor("ni hao", 99))
        assertEquals("▏ni hao", TvInputView.formatPreeditWithCursor("ni hao", -1))
    }

    "multibyte chinese prefix counts utf8 bytes without splitting characters" {
        assertEquals("▏你好ma", TvInputView.formatPreeditWithCursor("你好ma", 0))
        assertEquals("你▏好ma", TvInputView.formatPreeditWithCursor("你好ma", 3))
        assertEquals("你▏好ma", TvInputView.formatPreeditWithCursor("你好ma", 4))
        assertEquals("你好▏ma", TvInputView.formatPreeditWithCursor("你好ma", 6))
        assertEquals("你好m▏a", TvInputView.formatPreeditWithCursor("你好ma", 7))
        assertEquals("你好ma▏", TvInputView.formatPreeditWithCursor("你好ma", 8))
        assertEquals("你好ma▏", TvInputView.formatPreeditWithCursor("你好ma", 100))
    }

    "surrogate pair four byte utf8 character counts four bytes" {
        assertEquals("▏😀a", TvInputView.formatPreeditWithCursor("😀a", 0))
        assertEquals("▏😀a", TvInputView.formatPreeditWithCursor("😀a", 2))
        assertEquals("😀▏a", TvInputView.formatPreeditWithCursor("😀a", 4))
        assertEquals("😀a▏", TvInputView.formatPreeditWithCursor("😀a", 5))
    }

    "strips librime soft cursor caret and adjusts byte offset for single cursor" {
        assertEquals("▏ni hao", TvInputView.formatPreeditWithCursor("\u2038ni hao", 0))
        assertEquals("ni ▏hao", TvInputView.formatPreeditWithCursor("ni \u2038hao", 3))
        assertEquals("ni hao▏", TvInputView.formatPreeditWithCursor("ni hao\u2038", 6))
        assertEquals("ni h▏ao", TvInputView.formatPreeditWithCursor("ni \u2038hao", 7))
        assertEquals("ni ▏hao", TvInputView.formatPreeditWithCursor("ni h\u2038ao", 3))
        assertEquals("你▏好ma", TvInputView.formatPreeditWithCursor("你\u2038好ma", 6))
        assertEquals("你好▏ma", TvInputView.formatPreeditWithCursor("你\u2038好ma", 9))
        assertEquals("▏", TvInputView.formatPreeditWithCursor("\u2038", 0))
    }

    "converts code point cursor offset to utf8 bytes" {
        assertEquals(0, TvInputView.codePointsToUtf8Bytes("你hao", 0))
        assertEquals(3, TvInputView.codePointsToUtf8Bytes("你hao", 1))
        assertEquals(6, TvInputView.codePointsToUtf8Bytes("你hao", 4))
        assertEquals(4, TvInputView.codePointsToUtf8Bytes("ni jao", 4))
    }
})
