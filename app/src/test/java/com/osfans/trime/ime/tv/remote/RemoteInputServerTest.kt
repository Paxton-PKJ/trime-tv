package com.osfans.trime.ime.tv.remote

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class RemoteInputServerTest : StringSpec({
    "occupied preferred port falls back and advertises actual port" {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { occupied ->
            RemoteInputServer(InetAddress.getLoopbackAddress(), occupied.localPort, { true }, { RemoteResponse(200, "{}") }).use { server ->
                (server.port != occupied.localPort) shouldBe true
                server.start()
                wire(server, "GET / HTTP/1.1\r\nHost: ${server.authority}\r\n\r\n") shouldBe 200
            }
        }
    }
    "strict framing and same origin reject before handler" {
        var calls = 0
        RemoteInputServer(InetAddress.getLoopbackAddress(), 0, { true }, {
            calls++; RemoteResponse(200, "{}")
        }).use { server ->
            server.start()
            fun post(extra: String, body: ByteArray = "{}".toByteArray(), origin: Boolean = true): Int = wire(server,
                "POST /api/pair HTTP/1.1\r\nHost: ${server.authority}\r\n" +
                    (if (origin) "Origin: ${server.origin}\r\n" else "") +
                    "Content-Type: application/json\r\n$extra\r\n", body)
            post("Content-Length: 2\r\n") shouldBe 200
            calls shouldBe 1
            post("") shouldBe 411
            post("Content-Length: 2\r\nContent-Length: 2\r\n") shouldBe 400
            post("Content-Length: 2\r\nTransfer-Encoding: chunked\r\n") shouldBe 400
            post("Content-Length: -1\r\n") shouldBe 400
            post("Content-Length: 65537\r\n") shouldBe 413
            post("Content-Length: 3\r\n") shouldBe 400 // truncated after client half-close
            post("Content-Length: 2\r\n", byteArrayOf(0xc3.toByte(), 0x28)) shouldBe 400
            post("Content-Length: 2\r\n", origin = false) shouldBe 403
            post("Content-Length: 2\r\nOrigin: http://evil.invalid\r\n", origin = false) shouldBe 403
            wire(server, "GET / HTTP/1.1\r\nHost: evil.invalid\r\n\r\n") shouldBe 403
            wire(server, "GET / HTTP/1.1\r\nHost: ${server.authority}\r\nX-Pad: ${"a".repeat(8200)}\r\n\r\n") shouldBe 431
            wire(server, "GET / HTTP/1.1\nHost: ${server.authority}\n\n") shouldBe 400
            calls shouldBe 1
        }
    }
    "closing releases listeners and queued slow sockets without unbounded threads" {
        val server = RemoteInputServer(InetAddress.getLoopbackAddress(), 0, { true }, { RemoteResponse(200, "{}") })
        val port = server.port
        server.start()
        val clients = mutableListOf<Socket>()
        try {
            // Saturating the listener may reject at the OS backlog before accept() runs.
            // That is an allowed overload result; every successfully opened socket still needs cleanup.
            repeat(24) {
                try { clients.add(Socket(InetAddress.getLoopbackAddress(), port)) }
                catch (_: java.net.ConnectException) { /* Bounded backlog rejected excess load. */ }
            }
            (clients.size >= 4) shouldBe true
            Thread.sleep(150)
            (Thread.getAllStackTraces().keys.count { it.name == "tv-http-worker" } <= 4) shouldBe true
            clients.forEach { it.close() }
            Thread.sleep(200)
            wire(server, "GET / HTTP/1.1\r\nHost: ${server.authority}\r\n\r\n") shouldBe 200
        } finally { server.close(); clients.forEach { it.close() } }
        val deadline = System.nanoTime() + 1_000_000_000L
        while (true) {
            try {
                ServerSocket().use {
                    it.reuseAddress = true
                    it.bind(java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port))
                }
                break
            } catch (e: java.net.BindException) {
                if (System.nanoTime() >= deadline) throw e
                Thread.sleep(25)
            }
        }
    }
    "five second total deadline releases slow requests and listener remains usable" {
        RemoteInputServer(InetAddress.getLoopbackAddress(), 0, { true }, { RemoteResponse(200, "{}") }).use { server ->
            server.start()
            Socket(InetAddress.getLoopbackAddress(), server.port).use { slow ->
                slow.soTimeout = 6500
                slow.getOutputStream().write('G'.code)
                val trickle = Thread {
                    try {
                        repeat(20) { Thread.sleep(400); slow.getOutputStream().write('a'.code) }
                    } catch (_: Exception) { /* Connection deadline or test cleanup. */ }
                }.apply { isDaemon = true; start() }
                try {
                    val started = System.nanoTime()
                    slow.getInputStream().read() shouldBe -1
                    ((System.nanoTime() - started) / 1_000_000 in 4000..6500) shouldBe true
                } finally { trickle.interrupt(); trickle.join(1000) }
            }
            wire(server, "GET / HTTP/1.1\r\nHost: ${server.authority}\r\n\r\n") shouldBe 200
        }
    }
    "peer filter closes untrusted connection without invoking handler" {
        var called = false
        RemoteInputServer(InetAddress.getLoopbackAddress(), 0, { false }, { called = true; RemoteResponse(200, "{}") }).use { server ->
            server.start()
            Socket(InetAddress.getLoopbackAddress(), server.port).use { it.getInputStream().read() shouldBe -1 }
            called shouldBe false
        }
    }
})

private fun wire(server: RemoteInputServer, headers: String, body: ByteArray = byteArrayOf()): Int =
    Socket(InetAddress.getLoopbackAddress(), server.port).use { socket ->
        socket.soTimeout = 6500
        socket.getOutputStream().apply { write(headers.toByteArray()); write(body); flush() }
        socket.shutdownOutput()
        socket.getInputStream().bufferedReader().readLine().split(' ')[1].toInt()
    }
