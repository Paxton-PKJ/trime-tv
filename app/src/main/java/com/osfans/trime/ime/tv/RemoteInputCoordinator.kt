// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.os.Build
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.remote.*
import com.osfans.trime.ime.tv.session.*
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

data class PhoneInputState(val url: String, val connected: Boolean)

/** Owned solely by the currently visible IME/editor. It never retains an InputConnection. */
class RemoteInputCoordinator(
    private val service: TrimeInputMethodService,
    private val unavailableReason: () -> String?,
    private val changed: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val sessions = EditorSessionController { check(Looper.myLooper() == Looper.getMainLooper()) }
    private val pairing = PairingManager()
    private var server: RemoteInputServer? = null
    private var address: LanAddress? = null
    private var url: String? = null
    private val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    val active get() = server != null
    val state: PhoneInputState? get() = url?.let { PhoneInputState(it, pairing.connected()) }

    private val monitor = object : Runnable {
        override fun run() {
            if (!active) return
            if (pairing.expired() || !sessions.isActive() || !sameNetwork()) { stop(); return }
            main.postDelayed(this, 1000)
        }
    }

    private fun sameNetwork() = runCatching { LanAddressResolver.resolve() == address }.getOrDefault(false)

    fun open(): String? {
        check(Looper.myLooper() == Looper.getMainLooper())
        stop()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return "手机输入需要 Android 7.0 或更新版本"
        unavailableReason()?.let { return it }
        val lan = runCatching { LanAddressResolver.resolve() }.getOrNull() ?: return "未找到可用的 Wi-Fi 或有线局域网地址"
        val sink = InputConnectionSink({ service.currentInputConnection }, { service.currentInputEditorInfo },
            { service.isInputViewShown && unavailableReason() == null })
        if (!sink.isActive()) return "当前没有可用输入框"
        val epoch = sessions.begin(sink)
        val pair = pairing.open(epoch)
        address = lan
        return try {
            val protocol = RemoteInputProtocol(sessions, pairing, ::dispatch,
                { service.currentInputEditorInfo?.let(EditorPolicy::action) },
                { path -> service.assets.open("tv-web/$path").bufferedReader().use { it.readText() } },
                { changed() })
            val listener = RemoteInputServer(lan.address, acceptsPeer = lan::accepts, handler = protocol::handle)
            server = listener
            url = "${listener.origin}/#pair=$pair"
            val initialNetwork = connectivity.activeNetwork
            callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    main.post { if (server === listener && (network != initialNetwork || !sameNetwork())) stop() }
                }
                override fun onLost(network: Network) { main.post { if (server === listener) stop() } }
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    main.post { if (server === listener && !sameNetwork()) stop() }
                }
            }.also { connectivity.registerDefaultNetworkCallback(it) }
            listener.start()
            main.postDelayed(monitor, 1000)
            changed()
            null
        } catch (_: Exception) {
            stop()
            "无法启动手机输入，请检查局域网后重试"
        }
    }

    private fun dispatch(block: () -> RemoteResponse): RemoteResponse {
        val task = FutureTask { block() }
        if (!main.post(task)) return RemoteResponse(503, "{\"error\":\"ENDED\"}")
        return try { task.get(3, TimeUnit.SECONDS) }
        catch (_: Exception) {
            // Cancel a queued task. If already executing, its result is uncertain; never invent a new seq.
            task.cancel(false)
            RemoteResponse(503, "{\"error\":\"UNCERTAIN\"}")
        }
    }

    fun stop() {
        check(Looper.myLooper() == Looper.getMainLooper())
        pairing.close()
        sessions.end()
        main.removeCallbacks(monitor)
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        server?.close()
        server = null
        address = null
        url = null
        changed()
    }
}
