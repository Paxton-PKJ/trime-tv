// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.session

import java.util.UUID

data class EditorEpoch(val sessionId: String, val generation: Long)
sealed interface RemoteAction {
    data class Insert(val text: String) : RemoteAction
    data object Backspace : RemoteAction
    data object EditorAction : RemoteAction
}
data class RemoteCommand(val epoch: EditorEpoch, val seq: Long, val action: RemoteAction)
enum class SubmitStatus {
    COMMITTED, DUPLICATE, STALE_SESSION, OUT_OF_ORDER, EXPIRED_SEQUENCE,
    NO_EDITOR, INVALID_ACTION, UNCERTAIN,
}
data class SubmitResult(val seq: Long, val status: SubmitStatus)
interface EditorSink {
    fun isActive(): Boolean
    fun insert(text: String): Boolean
    fun backspace(): Boolean
    fun editorAction(): Boolean
}
interface EditorSessions {
    fun begin(sink: EditorSink): EditorEpoch
    fun end()
    fun submit(command: RemoteCommand): SubmitResult
}

/** Single-threaded reducer. Even a failed IPC may have written: consume and cache its sequence. */
class EditorSessionController(private val checkThread: () -> Unit = ownerThreadCheck()) : EditorSessions {
    private var generation = 0L
    var epoch: EditorEpoch? = null
        private set
    var lastSeq = 0L
        private set
    private var sink: EditorSink? = null
    private val results = LinkedHashMap<Long, SubmitStatus>()

    val lastStatus: SubmitStatus?
        get() { checkThread(); return results[lastSeq] }

    override fun begin(sink: EditorSink): EditorEpoch {
        checkThread()
        end()
        this.sink = sink
        return EditorEpoch(UUID.randomUUID().toString(), ++generation).also { epoch = it }
    }

    override fun end() {
        checkThread()
        epoch = null
        sink = null
        lastSeq = 0
        results.clear()
    }

    fun isActive(): Boolean {
        checkThread()
        return epoch != null && runCatching { sink?.isActive() == true }.getOrDefault(false)
    }

    override fun submit(command: RemoteCommand): SubmitResult {
        checkThread()
        fun result(status: SubmitStatus) = SubmitResult(command.seq, status)
        if (command.epoch != epoch) return result(SubmitStatus.STALE_SESSION)
        if (!isActive()) return result(SubmitStatus.NO_EDITOR)
        results[command.seq]?.let {
            return result(if (it == SubmitStatus.COMMITTED) SubmitStatus.DUPLICATE else it)
        }
        if (command.seq <= lastSeq) return result(SubmitStatus.EXPIRED_SEQUENCE)
        if (lastSeq == Long.MAX_VALUE || command.seq != lastSeq + 1) return result(SubmitStatus.OUT_OF_ORDER)
        if (command.action is RemoteAction.Insert && !UnicodeText.validInsert(command.action.text)) {
            return result(SubmitStatus.INVALID_ACTION)
        }
        // Reserve before crossing the editor boundary. Never retry a possibly successful IPC.
        lastSeq = command.seq
        results[command.seq] = SubmitStatus.UNCERTAIN
        val accepted = runCatching {
            when (val action = command.action) {
                is RemoteAction.Insert -> sink!!.insert(action.text)
                RemoteAction.Backspace -> sink!!.backspace()
                RemoteAction.EditorAction -> sink!!.editorAction()
            }
        }.getOrDefault(false)
        val status = if (accepted) SubmitStatus.COMMITTED else SubmitStatus.UNCERTAIN
        // An editor action may synchronously end this session.
        if (epoch == command.epoch) {
            results[command.seq] = status
            if (results.size > 256) results.remove(results.keys.first())
        }
        return result(status)
    }
}

private fun ownerThreadCheck(): () -> Unit {
    val owner = Thread.currentThread()
    return { check(Thread.currentThread() === owner) { "Editor sessions are thread confined" } }
}

object UnicodeText {
    fun validInsert(text: String): Boolean {
        if (text.isEmpty()) return false
        var count = 0
        var i = 0
        while (i < text.length) {
            val ch = text[i++]
            if (ch == '\u0000' || ch.isLowSurrogate()) return false
            if (ch.isHighSurrogate() && (i == text.length || !text[i++].isLowSurrogate())) return false
            if (++count > 4096) return false
        }
        return true
    }

    fun previousCodePointUnits(before: CharSequence): Int {
        if (before.isEmpty()) return 0
        val last = before.last()
        return when {
            last.isHighSurrogate() -> 0
            last.isLowSurrogate() -> if (before.length >= 2 && before[before.length - 2].isHighSurrogate()) 2 else 0
            else -> 1
        }
    }
}
