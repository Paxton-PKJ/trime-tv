package com.osfans.trime.ime.tv.remote

import com.osfans.trime.ime.tv.session.*
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.*

class RemoteInputProtocolTest : StringSpec({
    "state exposes actual outcome rather than equating a reserved sequence with success" {
        val f = ProtocolFixture()
        val token = f.pair()
        fun state() = Json.parseToJsonElement(f.protocol.handle(RemoteRequest(
            "GET", "/api/state", mapOf("authorization" to "Bearer $token"), "",
        )).body).jsonObject
        state()["lastStatus"] shouldBe JsonNull
        f.call(token).code shouldBe 200
        state()["lastStatus"]?.jsonPrimitive?.content shouldBe "COMMITTED"
        f.accepted = false
        f.call(token, seq = 2).code shouldBe 409
        state()["lastSeq"]?.jsonPrimitive?.long shouldBe 2L
        state()["lastStatus"]?.jsonPrimitive?.content shouldBe "UNCERTAIN"
        f.call(token, seq = 2).body.contains("UNCERTAIN") shouldBe true
        f.calls shouldBe 2
    }
    "expired QR cannot pair and page modules have executable MIME types" {
        val f = ProtocolFixture()
        f.time = 120000
        f.protocol.handle(RemoteRequest("POST", "/api/pair", mapOf("authorization" to "Bearer ${f.pairToken}"), "{}")).code shouldBe 401
        f.calls shouldBe 0
        f.protocol.handle(RemoteRequest("GET", "/queue.js", emptyMap(), "")).contentType shouldBe "text/javascript; charset=utf-8"
    }
    "backspace and editor action are independent of draft text and deduplicate" {
        val f = ProtocolFixture()
        val token = f.pair()
        f.call(token, type = "backspace", text = null).code shouldBe 200
        f.call(token, type = "backspace", text = null).body.contains("DUPLICATE") shouldBe true
        f.call(token, seq = 2, type = "editor_action", text = null).code shouldBe 200
        f.calls shouldBe 2
    }
    "paired commands preserve epochs and deduplicate lost acknowledgement" {
        val f = ProtocolFixture()
        val token = f.pair()
        f.call(token, seq = 2).code shouldBe 409
        f.call(token).body.contains("COMMITTED") shouldBe true
        f.call(token).body.contains("DUPLICATE") shouldBe true
        f.calls shouldBe 1
        f.call(token, epoch = EditorEpoch("other", 2), seq = 2).code shouldBe 409
        f.calls shouldBe 1
    }
    "authentication, invalid payloads and second client never write" {
        val f = ProtocolFixture()
        f.protocol.handle(RemoteRequest("POST", "/api/command", emptyMap(), "{}")).code shouldBe 401
        val token = f.pair()
        f.protocol.handle(RemoteRequest("POST", "/api/pair", mapOf("authorization" to "Bearer ${f.pairToken}"), "{}")).code shouldBe 401
        f.call(token, text = "x".repeat(4097)).code shouldBe 400
        f.call(token, type = "unknown").code shouldBe 400
        f.protocol.handle(RemoteRequest("POST", "/api/command", mapOf("authorization" to "Bearer $token"), "{")).code shouldBe 400
        f.calls shouldBe 0
    }
    "queued command is reauthorized after lifecycle revocation" {
        val f = ProtocolFixture()
        val token = f.pair()
        f.beforeDispatch = { f.pairing.close(); f.sessions.end() }
        f.call(token).code shouldBe 401
        f.calls shouldBe 0
    }
    "polling cannot keep an idle editor alive" {
        val f = ProtocolFixture()
        val token = f.pair()
        f.time = 599999
        f.protocol.handle(RemoteRequest("GET", "/api/state", mapOf("authorization" to "Bearer $token"), "")).code shouldBe 200
        f.time = 600000
        f.call(token).code shouldBe 401
        f.calls shouldBe 0
    }
    "queued command cannot follow a reused credential into a new editor" {
        val f = ProtocolFixture()
        val token = f.pair()
        f.beforeDispatch = { f.sessions.end() }
        f.call(token).code shouldBe 409
        f.calls shouldBe 0
    }
    "rate limit does not consume next sequence" {
        val f = ProtocolFixture()
        val token = f.pair()
        for (seq in 1L..10L) f.call(token, seq = seq).code shouldBe 200
        f.call(token, seq = 11).code shouldBe 429
        f.time = 1000
        f.call(token, seq = 11).code shouldBe 200
        f.calls shouldBe 11
    }
    "LAN subnet matching excludes outside addresses" {
        val ip = java.net.InetAddress.getByName("192.168.5.7") as java.net.Inet4Address
        val lan = LanAddress(ip, 24, "eth0")
        lan.accepts(java.net.InetAddress.getByName("192.168.5.8")) shouldBe true
        lan.accepts(java.net.InetAddress.getByName("192.168.6.8")) shouldBe false
        lan.accepts(java.net.InetAddress.getLoopbackAddress()) shouldBe false
    }
})

private class ProtocolFixture {
    var time = 0L
    var calls = 0
    var accepted = true
    var beforeDispatch: () -> Unit = {}
    val sessions = EditorSessionController()
    val pairing = PairingManager { time }
    val epoch = sessions.begin(object : EditorSink {
        override fun isActive() = true
        override fun insert(text: String): Boolean { calls++; return accepted }
        override fun backspace(): Boolean { calls++; return accepted }
        override fun editorAction(): Boolean { calls++; return accepted }
    })
    val pairToken = pairing.open(epoch)
    val protocol = RemoteInputProtocol(sessions, pairing, { block -> beforeDispatch(); block() }, { 3 }, { "page" })
    fun pair(): String {
        val result = protocol.handle(RemoteRequest("POST", "/api/pair", mapOf("authorization" to "Bearer $pairToken"), "{}"))
        result.code shouldBe 200
        return Json.parseToJsonElement(result.body).jsonObject.getValue("clientToken").jsonPrimitive.content
    }
    fun call(token: String, seq: Long = 1, text: String? = "你好", type: String = "insert", epoch: EditorEpoch = this.epoch): RemoteResponse {
        val body = buildJsonObject {
            put("sessionId", epoch.sessionId); put("generation", epoch.generation); put("seq", seq)
            put("type", type); if (text != null) put("text", text)
        }
        return protocol.handle(RemoteRequest("POST", "/api/command", mapOf("authorization" to "Bearer $token"), body.toString()))
    }
}
