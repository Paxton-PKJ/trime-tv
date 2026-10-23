// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.remote

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class RemoteRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)
data class RemoteResponse(val code: Int, val body: String, val contentType: String = "application/json; charset=utf-8")
private class HttpFailure(val code: Int) : Exception()

/** One strict parser, one request per connection. No request/body or credential logging. */
class RemoteInputServer(
    address: InetAddress,
    preferredPort: Int = 18765,
    private val acceptsPeer: (InetAddress) -> Boolean,
    private val handler: (RemoteRequest) -> RemoteResponse,
) : AutoCloseable {
    private val listener = ServerSocket().apply {
        reuseAddress = true
        try { bind(java.net.InetSocketAddress(address, preferredPort), 16) }
        catch (e: java.net.BindException) {
            if (preferredPort == 0) throw e
            bind(java.net.InetSocketAddress(address, 0), 16)
        }
    }
    val port: Int get() = listener.localPort
    val authority = "${address.hostAddress}:$port"
    val origin = "http://$authority"
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val workers = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue(16),
        { task -> Thread(task, "tv-http-worker").apply { isDaemon = true } })
    private val deadlines = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "tv-http-deadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    @Volatile private var closed = false

    fun start() {
        Thread({
            while (!closed) {
                val socket = try { listener.accept() } catch (_: Exception) { break }
                if (closed || !acceptsPeer(socket.inetAddress)) { socket.close(); continue }
                sockets.add(socket)
                var deadline: java.util.concurrent.ScheduledFuture<*>? = null
                try {
                    socket.soTimeout = 5000
                    // Includes time spent queued, slow headers and body. A trickle cannot extend it.
                    deadline = deadlines.schedule({ runCatching { socket.close() } }, 5, TimeUnit.SECONDS)
                    val scheduled = deadline
                    workers.execute {
                        try { serve(socket) } finally {
                            scheduled.cancel(false); sockets.remove(socket); runCatching { socket.close() }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    deadline?.cancel(false)
                    sockets.remove(socket); socket.close()
                } catch (_: Exception) {
                    deadline?.cancel(false)
                    sockets.remove(socket); socket.close()
                }
            }
        }, "tv-http-accept").apply { isDaemon = true; start() }
    }

    private fun serve(socket: Socket) {
        val response = try { handler(parse(socket.getInputStream())) }
        catch (e: HttpFailure) { RemoteResponse(e.code, "{\"error\":\"INVALID_REQUEST\"}") }
        catch (_: Exception) { RemoteResponse(400, "{\"error\":\"INVALID_REQUEST\"}") }
        runCatching {
            val bytes = response.body.toByteArray(Charsets.UTF_8)
            val headers = "HTTP/1.1 ${response.code} Response\r\nContent-Type: ${response.contentType}\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\nCache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n" +
                "Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'\r\n\r\n"
            socket.getOutputStream().apply { write(headers.toByteArray(Charsets.US_ASCII)); write(bytes); flush() }
        }
    }

    private fun parse(input: InputStream): RemoteRequest {
        var headerBytes = 0
        fun line(): String {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) throw HttpFailure(400)
                if (++headerBytes > 8192) throw HttpFailure(431)
                if (b == 13) {
                    if (input.read() != 10) throw HttpFailure(400)
                    if (++headerBytes > 8192) throw HttpFailure(431)
                    return out.toString("US-ASCII")
                }
                if (b !in 32..126) throw HttpFailure(400)
                out.write(b)
            }
        }
        val first = line().split(' ')
        if (first.size != 3 || first[2] != "HTTP/1.1" || first[0] !in setOf("GET", "POST") ||
            !first[1].matches(Regex("/[a-zA-Z0-9/._-]*"))) throw HttpFailure(400)
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = line()
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0 || headers.size >= 64) throw HttpFailure(400)
            val name = line.substring(0, colon).lowercase(Locale.ROOT)
            if (!name.matches(Regex("[a-z0-9!#$%&'*+.^_`|~-]+")) || headers.containsKey(name)) throw HttpFailure(400)
            headers[name] = line.substring(colon + 1).trim(' ')
        }
        if (headers["host"] != authority) throw HttpFailure(403)
        if (headers.containsKey("transfer-encoding") || headers.containsKey("expect") ||
            headers.containsKey("upgrade")) throw HttpFailure(400)
        if (headers["origin"]?.let { it != origin } == true) throw HttpFailure(403)
        if (first[0] == "POST" && headers["origin"] != origin) throw HttpFailure(403)
        val length = headers["content-length"]?.let {
            if (!it.matches(Regex("[0-9]{1,10}"))) throw HttpFailure(400)
            it.toLongOrNull() ?: throw HttpFailure(400)
        }
        if (first[0] == "POST" && length == null) throw HttpFailure(411)
        if ((length ?: 0) > 65536) throw HttpFailure(413)
        if (first[0] == "GET" && length != null && length != 0L) throw HttpFailure(400)
        if (first[0] == "POST" && headers["content-type"]?.lowercase(Locale.ROOT) !in
            setOf("application/json", "application/json; charset=utf-8")) throw HttpFailure(415)
        val body = ByteArray((length ?: 0).toInt())
        var read = 0
        while (read < body.size) {
            val n = input.read(body, read, body.size - read)
            if (n <= 0) throw HttpFailure(400)
            read += n
        }
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString()
        } catch (_: Exception) { throw HttpFailure(400) }
        return RemoteRequest(first[0], first[1], headers, text)
    }

    override fun close() {
        closed = true
        runCatching { listener.close() }
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } }; sockets.clear() }
        workers.shutdownNow()
        deadlines.shutdownNow()
    }
}
