package com.osfans.trime.ime.tv.session

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.assertions.throwables.shouldThrow

class EditorSessionControllerTest : StringSpec({
    "stale request never writes into new editor" {
        val sessions = EditorSessionController()
        val first = FakeSink()
        val old = sessions.begin(first)
        val second = FakeSink()
        sessions.begin(second)
        sessions.submit(RemoteCommand(old, 1, RemoteAction.Insert("你好"))).status shouldBe SubmitStatus.STALE_SESSION
        first.text shouldBe ""
        second.text shouldBe ""
    }
    "lost acknowledgement retry writes only once" {
        val sessions = EditorSessionController()
        val sink = FakeSink()
        val epoch = sessions.begin(sink)
        val command = RemoteCommand(epoch, 1, RemoteAction.Insert("你好"))
        sessions.submit(command).status shouldBe SubmitStatus.COMMITTED
        sessions.submit(command).status shouldBe SubmitStatus.DUPLICATE
        sink.text shouldBe "你好"
        sink.calls shouldBe 1
    }
    "hidden or inactive editor cannot receive commands" {
        val sessions = EditorSessionController()
        val sink = FakeSink()
        val epoch = sessions.begin(sink)
        sink.active = false
        sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Insert("x"))).status shouldBe SubmitStatus.NO_EDITOR
        sink.calls shouldBe 0
        sessions.end()
        sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Insert("x"))).status shouldBe SubmitStatus.STALE_SESSION
    }
    "skip is rejected and evicted sequences never replay" {
        val sessions = EditorSessionController()
        val sink = FakeSink()
        val epoch = sessions.begin(sink)
        sessions.submit(RemoteCommand(epoch, 2, RemoteAction.Insert("x"))).status shouldBe SubmitStatus.OUT_OF_ORDER
        for (seq in 1L..257L) sessions.submit(RemoteCommand(epoch, seq, RemoteAction.Insert("x")))
        sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Insert("y"))).status shouldBe SubmitStatus.EXPIRED_SEQUENCE
        sink.calls shouldBe 257
    }
    "uncertain sink result and exceptions are cached without replay" {
        for (throws in listOf(false, true)) {
            val sessions = EditorSessionController()
            val sink = FakeSink().apply { fail = true; throwFailure = throws }
            val epoch = sessions.begin(sink)
            val cmd = RemoteCommand(epoch, 1, RemoteAction.Insert("x"))
            sessions.submit(cmd).status shouldBe SubmitStatus.UNCERTAIN
            sessions.submit(cmd).status shouldBe SubmitStatus.UNCERTAIN
            sink.calls shouldBe 1
        }
    }
    "invalid text does not consume sequence or call editor" {
        val sessions = EditorSessionController()
        val sink = FakeSink()
        val epoch = sessions.begin(sink)
        for (text in listOf("", "x".repeat(4097), "\uD800", "\uDC00", "a\u0000b")) {
            sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Insert(text))).status shouldBe SubmitStatus.INVALID_ACTION
        }
        sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Insert("😀".repeat(4096)))).status shouldBe SubmitStatus.COMMITTED
        sink.calls shouldBe 1
    }
    "main thread assertion runs before state mutations" {
        var allowed = true
        val sessions = EditorSessionController(checkThread = { check(allowed) })
        val epoch = sessions.begin(FakeSink())
        allowed = false
        shouldThrow<IllegalStateException> { sessions.end() }
        shouldThrow<IllegalStateException> { sessions.submit(RemoteCommand(epoch, 1, RemoteAction.Backspace)) }
    }
    "unicode deletion counts a surrogate pair as one code point" {
        UnicodeText.previousCodePointUnits("A😀") shouldBe 2
        UnicodeText.previousCodePointUnits("你好") shouldBe 1
        UnicodeText.previousCodePointUnits("\uD800") shouldBe 0
        UnicodeText.previousCodePointUnits("") shouldBe 0
    }
    "default reducer rejects calls from a different thread" {
        val sessions = EditorSessionController()
        sessions.begin(FakeSink())
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        Thread { try { sessions.end() } catch (error: Throwable) { failure.set(error) } }.apply { start(); join() }
        (failure.get() is IllegalStateException) shouldBe true
        sessions.isActive() shouldBe true
    }
})

private class FakeSink : EditorSink {
    var text = ""
    var active = true
    var calls = 0
    var fail = false
    var throwFailure = false
    override fun isActive() = active
    override fun insert(text: String): Boolean {
        calls++
        this.text += text
        if (throwFailure) error("synthetic failure")
        return !fail
    }
    override fun backspace(): Boolean { calls++; return true }
    override fun editorAction(): Boolean { calls++; return true }
}
