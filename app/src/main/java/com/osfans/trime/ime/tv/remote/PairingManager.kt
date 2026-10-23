// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.remote

import com.osfans.trime.ime.tv.session.EditorEpoch
import java.security.MessageDigest
import java.security.SecureRandom

data class PairedClient(val token: String, val epoch: EditorEpoch)

/** May be checked from workers; mutations and the second authorization are on the IME thread. */
class PairingManager(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val random = SecureRandom()
    private var epoch: EditorEpoch? = null
    private var pairToken: String? = null
    private var client: PairedClient? = null
    private var pairDeadline = 0L
    private var idleDeadline = 0L
    private var windowStart = 0L
    private var writes = 0

    private fun token(): String {
        val bytes = ByteArray(24).also(random::nextBytes)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        return buildString(32) {
            for (i in bytes.indices step 3) {
                val n = ((bytes[i].toInt() and 255) shl 16) or
                    ((bytes[i + 1].toInt() and 255) shl 8) or (bytes[i + 2].toInt() and 255)
                append(alphabet[n ushr 18]); append(alphabet[(n ushr 12) and 63])
                append(alphabet[(n ushr 6) and 63]); append(alphabet[n and 63])
            }
        }
    }
    private fun matches(a: String?, b: String) = a != null && b.length == 32 &&
        MessageDigest.isEqual(a.toByteArray(Charsets.US_ASCII), b.toByteArray(Charsets.US_ASCII))

    @Synchronized fun open(epoch: EditorEpoch): String {
        close()
        this.epoch = epoch
        pairDeadline = now() + 120_000
        idleDeadline = now() + 600_000
        return token().also { pairToken = it }
    }
    @Synchronized fun pair(token: String): PairedClient? {
        if (expired() || now() >= pairDeadline || !matches(pairToken, token) || client != null) return null
        pairToken = null
        return PairedClient(token(), epoch!!).also { client = it; idleDeadline = now() + 600_000 }
    }
    @Synchronized fun authorize(token: String): EditorEpoch? =
        if (!expired() && matches(client?.token, token)) epoch else null

    @Synchronized fun touch(token: String): Boolean {
        if (authorize(token) == null) return false
        idleDeadline = now() + 600_000
        return true
    }
    @Synchronized fun allowWrite(token: String): Boolean {
        if (authorize(token) == null) return false
        val time = now()
        if (time - windowStart >= 1000) { windowStart = time; writes = 0 }
        if (writes >= 10) return false
        writes++
        return true
    }
    @Synchronized fun expired(): Boolean {
        if (epoch == null) return true
        if (now() >= idleDeadline || (client == null && now() >= pairDeadline)) { close(); return true }
        return false
    }
    @Synchronized fun connected() = client != null && !expired()
    @Synchronized fun close() {
        epoch = null; pairToken = null; client = null
        pairDeadline = 0; idleDeadline = 0; windowStart = now(); writes = 0
    }
}
