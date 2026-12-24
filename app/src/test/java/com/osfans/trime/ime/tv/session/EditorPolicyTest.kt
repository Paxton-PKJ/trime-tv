// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.session

import android.text.InputType
import android.view.inputmethod.EditorInfo
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class EditorPolicyTest : StringSpec({
    "null editor is rejected for remote input and password check" {
        EditorPolicy.allowsRemote(null) shouldBe false
        EditorPolicy.isPassword(null) shouldBe false
    }

    "isPasswordInputType detects text and numeric password types only" {
        val passwords = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        passwords.forEach { EditorPolicy.isPasswordInputType(it) shouldBe true }

        val nonPasswords = listOf(
            InputType.TYPE_NULL,
            InputType.TYPE_CLASS_TEXT,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_DATETIME,
        )
        nonPasswords.forEach { EditorPolicy.isPasswordInputType(it) shouldBe false }
    }

    "actionFor supports normal, TYPE_NULL, password, custom action and suppresses multiline or no-enter" {
        val normal = InputType.TYPE_CLASS_TEXT
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val multiline = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE

        EditorPolicy.actionFor(normal, EditorInfo.IME_ACTION_SEARCH, null, 0) shouldBe EditorInfo.IME_ACTION_SEARCH
        EditorPolicy.actionFor(InputType.TYPE_NULL, EditorInfo.IME_ACTION_DONE, null, 0) shouldBe EditorInfo.IME_ACTION_DONE
        EditorPolicy.actionFor(password, EditorInfo.IME_ACTION_DONE, null, 0) shouldBe EditorInfo.IME_ACTION_DONE
        EditorPolicy.actionFor(normal, EditorInfo.IME_ACTION_SEARCH, "GoNow", 42) shouldBe 42

        EditorPolicy.actionFor(normal, EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION, null, 0) shouldBe null
        EditorPolicy.actionFor(multiline, EditorInfo.IME_ACTION_DONE, null, 0) shouldBe null
        EditorPolicy.actionFor(normal, EditorInfo.IME_ACTION_NONE, null, 0) shouldBe null
        EditorPolicy.actionFor(normal, EditorInfo.IME_ACTION_UNSPECIFIED, null, 0) shouldBe null
    }
})
