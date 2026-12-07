// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv

import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.RimeApi
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.candidates.CandidateRequest
import com.osfans.trime.ime.tv.candidates.MeasuredCandidate
import com.osfans.trime.ime.tv.candidates.TvCandidateSource
import com.osfans.trime.ime.tv.session.UnicodeText

/** All operations share the service's ordered Rime queue and editor-revision guard. */
class TvRimeAdapter(private val service: TrimeInputMethodService) : TvCandidateSource {
    var candidateRequestIsCurrent: (CandidateRequest) -> Boolean = { false }
    var measureCandidate: (String) -> Int = { 1 }

    override suspend fun fetch(startIndex: Int, limit: Int, request: CandidateRequest): List<MeasuredCandidate> {
        if (!candidateRequestIsCurrent(request)) return emptyList()
        var result = emptyList<MeasuredCandidate>()
        var failure: Exception? = null
        service.postTvRimeJob(isCurrent = { candidateRequestIsCurrent(request) }) {
            try {
                result = getCandidates(startIndex, limit.coerceIn(1, 32)).mapIndexed { offset, candidate ->
                    MeasuredCandidate(startIndex + offset, candidate.text, measureCandidate(candidate.text))
                }
            } catch (error: Exception) {
                failure = error
            }
        }?.join()
        failure?.let { throw it }
        return result
    }

    override suspend fun select(globalIndex: Int, request: CandidateRequest): Boolean {
        if (!candidateRequestIsCurrent(request)) return false
        var selected = false
        service.postTvRimeJob(isCurrent = { candidateRequestIsCurrent(request) }) {
            selected = selectCandidateIfCurrent(globalIndex, global = true) { candidateRequestIsCurrent(request) }
            // Keep the request alive through the native guard; invalidate on the IME
            // thread only after JNI actually selected it, never before dispatching.
            if (selected) service.invalidateTvCandidates()
        }?.join()
        return selected
    }

    private fun mutate(block: suspend RimeApi.() -> Unit): kotlinx.coroutines.Job? {
        service.invalidateTvCandidates()
        return service.postTvRimeJob(block = block)
    }

    fun typeAscii(codePoint: Int) = mutate { processKey(codePoint) }
    fun cancelComposition() = mutate { clearComposition() }
    fun toggleLanguage() {
        service.invalidateTvCandidates()
        val revision = service.tvEditorRevision
        service.postTvRimeJob {
            if (statusCached.isComposing) commitComposition()
            if (service.isTvEditorCurrent(revision)) setRuntimeOption("ascii_mode", !statusCached.isAsciiMode)
        }
    }
    fun insertLiteral(text: String) {
        service.invalidateTvCandidates()
        val revision = service.tvEditorRevision
        service.postTvRimeJob {
            if (statusCached.isComposing) commitComposition()
            if (service.isTvEditorCurrent(revision)) service.commitText(text)
        }
    }
    fun backspace() = mutate {
        if (statusCached.isComposing) {
            processKey(RimeKeyMapping.RimeKey_BackSpace)
        } else {
            val ic = service.currentInputConnection ?: return@mutate
            when {
                !ic.getSelectedText(0).isNullOrEmpty() -> ic.commitText("", 1)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> ic.deleteSurroundingTextInCodePoints(1, 0)
                else -> ic.getTextBeforeCursor(2, 0)?.let { before ->
                    val units = UnicodeText.previousCodePointUnits(before)
                    if (units > 0) ic.deleteSurroundingText(units, 0)
                }
            }
        }
    }
    fun editorAction() {
        service.invalidateTvCandidates()
        val revision = service.tvEditorRevision
        service.postTvRimeJob {
            if (statusCached.isComposing) commitComposition()
            if (!service.isTvEditorCurrent(revision)) return@postTvRimeJob
            val info = service.currentInputEditorInfo ?: return@postTvRimeJob
            val action = actionId(info)
            if (action != null) service.currentInputConnection?.performEditorAction(action)
            else service.commitText("\n")
        }
    }
    fun moveCursor(right: Boolean) = mutate {
        if (statusCached.isComposing) {
            if (right) {
                val cleanPreedit = compositionCached.preedit.orEmpty().replace("\u2038", "")
                val cleanCodePoints = cleanPreedit.codePointCount(0, cleanPreedit.length)
                if (compositionCached.cursorPos < cleanCodePoints) processKey(RIME_KEY_KP_RIGHT)
            } else {
                if (compositionCached.cursorPos > 0) processKey(RIME_KEY_KP_LEFT)
            }
        } else {
            service.sendDownUpKeyEvent(if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
        }
    }

    companion object {
        // X11 XK_KP_Left / XK_KP_Right keysyms (librime navigator binds these to LeftByChar / RightByChar).
        private const val RIME_KEY_KP_LEFT = 0xff96
        private const val RIME_KEY_KP_RIGHT = 0xff98

        private fun actionId(info: EditorInfo): Int? {
            if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
                (info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
                    info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
            ) return null
            if (!info.actionLabel.isNullOrEmpty() && info.actionId != 0) return info.actionId
            return (info.imeOptions and EditorInfo.IME_MASK_ACTION).takeIf { it in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS }
        }
        fun actionLabel(info: EditorInfo?): String {
            if (info == null) return "完成"
            val action = actionId(info) ?: return "换行"
            if (!info.actionLabel.isNullOrEmpty()) return info.actionLabel.toString()
            return when (action) {
                EditorInfo.IME_ACTION_SEARCH -> "搜索"
                EditorInfo.IME_ACTION_GO -> "前往"
                EditorInfo.IME_ACTION_SEND -> "发送"
                EditorInfo.IME_ACTION_NEXT -> "下一项"
                EditorInfo.IME_ACTION_PREVIOUS -> "上一项"
                else -> "完成"
            }
        }
    }
}
