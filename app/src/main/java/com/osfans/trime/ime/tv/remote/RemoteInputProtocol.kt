// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.remote

import com.osfans.trime.ime.tv.session.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable private data class CommandBody(
    val sessionId: String, val generation: Long, val seq: Long, val type: String, val text: String? = null,
)
@Serializable private data class PairBody(
    val clientToken: String, val sessionId: String, val generation: Long,
    val nextSeq: Long = 1, val idleTimeoutSeconds: Int = 600,
)
@Serializable private data class StateBody(
    val sessionId: String, val generation: Long, val active: Boolean, val editorAction: Int?, val lastSeq: Long,
    val lastStatus: String?,
)
@Serializable private data class ResultBody(val seq: Long, val status: String)

/** The dispatch bridge must run the whole block on the IME thread, including reauthorization. */
class RemoteInputProtocol(
    private val sessions: EditorSessionController,
    private val pairing: PairingManager,
    private val dispatch: (() -> RemoteResponse) -> RemoteResponse,
    private val editorAction: () -> Int?,
    private val asset: (String) -> String?,
    private val onPaired: () -> Unit = {},
) {
    private val json = Json { encodeDefaults = true }
    fun handle(request: RemoteRequest): RemoteResponse {
        if (request.method == "GET" && request.path in setOf("/", "/app.js", "/queue.js", "/style.css")) {
            val path = if (request.path == "/") "index.html" else request.path.drop(1)
            val body = asset(path) ?: return error(404, "NOT_FOUND")
            return RemoteResponse(200, body, when (path) {
                "app.js", "queue.js" -> "text/javascript; charset=utf-8"
                "style.css" -> "text/css; charset=utf-8"
                else -> "text/html; charset=utf-8"
            })
        }
        if (request.path !in setOf("/api/pair", "/api/state", "/api/command")) return error(404, "NOT_FOUND")
        if (request.method != if (request.path == "/api/state") "GET" else "POST") return error(405, "METHOD")
        val auth = request.headers["authorization"] ?: return error(401, "UNAUTHORIZED")
        if (!auth.matches(Regex("Bearer [A-Za-z0-9_-]{32}"))) return error(401, "UNAUTHORIZED")
        val token = auth.substring(7)
        if (request.path == "/api/pair") {
            if (request.body != "{}") return error(400, "INVALID_ACTION")
            return dispatch {
                if (!sessions.isActive()) return@dispatch error(409, "NO_EDITOR")
                val client = pairing.pair(token) ?: return@dispatch error(401, "UNAUTHORIZED")
                if (client.epoch != sessions.epoch) return@dispatch error(409, "STALE_SESSION")
                onPaired()
                RemoteResponse(200, json.encodeToString(PairBody(client.token, client.epoch.sessionId, client.epoch.generation)))
            }
        }
        // Reject before queueing and again on the IME thread.
        if (pairing.authorize(token) == null) return error(401, "UNAUTHORIZED")
        val command = if (request.path == "/api/command") {
            val body = try { json.decodeFromString<CommandBody>(request.body) }
            catch (_: SerializationException) { return error(400, "INVALID_ACTION") }
            catch (_: IllegalArgumentException) { return error(400, "INVALID_ACTION") }
            val action = when (body.type) {
                "insert" -> if (body.text != null && UnicodeText.validInsert(body.text)) RemoteAction.Insert(body.text) else null
                "backspace" -> if (body.text == null) RemoteAction.Backspace else null
                "editor_action" -> if (body.text == null) RemoteAction.EditorAction else null
                else -> null
            } ?: return error(400, "INVALID_ACTION")
            if (body.sessionId.length > 64 || body.generation < 1 || body.seq < 1) return error(400, "INVALID_ACTION")
            RemoteCommand(EditorEpoch(body.sessionId, body.generation), body.seq, action)
        } else null
        return dispatch {
            val epoch = pairing.authorize(token) ?: return@dispatch error(401, "UNAUTHORIZED")
            if (epoch != sessions.epoch) return@dispatch error(409, "STALE_SESSION")
            if (!sessions.isActive()) return@dispatch error(409, "NO_EDITOR")
            if (command == null) {
                return@dispatch RemoteResponse(200, json.encodeToString(StateBody(
                    epoch.sessionId, epoch.generation, true, editorAction(), sessions.lastSeq, sessions.lastStatus?.name,
                )))
            }
            if (command.epoch != epoch) return@dispatch error(409, "STALE_SESSION")
            if (!pairing.allowWrite(token)) return@dispatch error(429, "RATE_LIMITED")
            if (command.action == RemoteAction.EditorAction && editorAction() == null) return@dispatch error(400, "INVALID_ACTION")
            val result = sessions.submit(command)
            if (result.status in setOf(SubmitStatus.COMMITTED, SubmitStatus.DUPLICATE)) pairing.touch(token)
            val code = when (result.status) {
                SubmitStatus.COMMITTED, SubmitStatus.DUPLICATE -> 200
                SubmitStatus.INVALID_ACTION -> 400
                else -> 409
            }
            RemoteResponse(code, json.encodeToString(ResultBody(result.seq, result.status.name)))
        }
    }
    private fun error(code: Int, status: String) = RemoteResponse(code, "{\"error\":\"$status\"}")
}
