// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.daemon

import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.osfans.trime.R
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimeMaintenanceMutex
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.ime.tv.setup.AndroidTvRimeSetupBackend
import com.osfans.trime.ime.tv.setup.SetupReason
import com.osfans.trime.ime.tv.setup.SetupRequest
import com.osfans.trime.ime.tv.setup.TvRimeSetup
import com.osfans.trime.ime.tv.setup.TvRimeSetupCoordinator
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ime.tv.setup.TvRimeSessionGate
import com.osfans.trime.ime.tv.setup.TvSessionClosed
import com.osfans.trime.ime.tv.setup.isTvDevice
import com.osfans.trime.core.lifecycleScope
import com.osfans.trime.core.whenReady
import com.osfans.trime.ui.main.LogActivity
import com.osfans.trime.util.DeployNotification
import com.osfans.trime.util.appContext
import com.osfans.trime.util.readText
import com.osfans.trime.util.subprocess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import splitties.systemservices.notificationManager
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Manage the singleton instance of [Rime]
 *
 * To use rime, client should call [createSession] to obtain a [RimeSession],
 * and call [destroySession] on client destroyed. Client should not leak the instance of [RimeApi],
 * and must use [RimeSession] to access rime functionalities.
 *
 * The instance of [Rime] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [Rime.finalize] will be called.
 *
 * Functions are thread-safe in this class.
 *
 * Adapted from [fcitx5-android/FcitxDaemon.kt](https://github.com/fcitx5-android/fcitx5-android/blob/364afb44dcf0d9e3db3d43a21a32601b2190cbdf/app/src/main/java/org/fcitx/fcitx5/android/daemon/FcitxDaemon.kt)
 */
object RimeDaemon {
    private val realRime by lazy { Rime() }

    private val rimeImpl by lazy {
        object : RimeApi by realRime {
            // Keep the guarded operation explicit at the actual session boundary.
            // Its callback must reach Rime's dispatcher unchanged, before JNI selection.
            override suspend fun selectCandidateIfCurrent(idx: Int, global: Boolean, isCurrent: () -> Boolean): Boolean =
                realRime.selectCandidateIfCurrent(idx, global, isCurrent)
        }
    }

    private val sessions = mutableMapOf<String, RimeSession>()
    private val pendingTvSessions = mutableMapOf<String, RimeSession>()
    private val tvSessionGates = mutableMapOf<String, TvRimeSessionGate>()
    val isRuntimeReady get() = realRime.isReady
    val messageFlow get() = realRime.messageFlow
    fun isTvSessionReady(name: String): Boolean = lock.withLock { tvSessionGates[name]?.isReady == true }
    val tvSetup: TvRimeSetup by lazy {
        // Off Main: setup must not queue behind the first IME view being drawn.
        TvRimeSetupCoordinator(AndroidTvRimeSetupBackend(realRime), TrimeApplication.getInstance().coroutineScope + Dispatchers.Default) { work ->
            RimeMaintenanceMutex.withLock { work() }
        }
    }

    suspend fun acquireTvSession(name: String): RimeSession {
        val handle = createSession(name)
        handle.runOnReady { }
        return lock.withLock { sessions[name] ?: throw TvSessionClosed() }
    }

    private val lock = ReentrantLock()

    private fun establish(name: String, gate: TvRimeSessionGate? = null) = object : RimeSession {
        private inline fun <T> ensureEstablished(block: () -> T) = if (name in sessions) {
            block()
        } else {
            throw IllegalStateException("Session $name is not established")
        }

        override fun <T> run(block: suspend RimeApi.() -> T): T = ensureEstablished {
            gate?.checkReady()
            runBlocking { block(rimeImpl) }
        }

        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = ensureEstablished {
            if (gate != null) {
                gate.awaitReady()
                gate.checkReady()
                block(rimeImpl)
            } else realRime.lifecycle.whenReady { block(rimeImpl) }
        }

        override fun runIfReady(block: suspend RimeApi.() -> Unit) {
            ensureEstablished {
                if (realRime.isReady && (gate == null || gate.isReady)) {
                    realRime.lifecycleScope.launch {
                        if (gate == null || gate.isReady) block(rimeImpl)
                    }
                }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = realRime.lifecycle.lifecycleScope
    }

    /** TV returns a gated handle immediately; it cannot register/start a native session before setup. */
    fun createSession(name: String, reason: SetupReason = SetupReason.ImeSession): RimeSession {
        if (isTvDevice()) return lock.withLock {
            sessions[name]?.let { return@withLock it }
            pendingTvSessions[name]?.let { return@withLock it }
            val gate = TvRimeSessionGate(tvSetup.state, TrimeApplication.getInstance().coroutineScope,
                prepare = { tvSetup.ensureReady(SetupRequest(reason)) }, engineReady = { realRime.isReady })
            val handle = object : RimeSession {
                override fun <T> run(block: suspend RimeApi.() -> T): T {
                    gate.checkReady()
                    return runBlocking { block(rimeImpl) }
                }
                override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T {
                    gate.awaitReady()
                    val established = RimeMaintenanceMutex.withLock { lock.withLock {
                        gate.checkReady()
                        if (pendingTvSessions[name] !== this) throw TvSessionClosed()
                        sessions.getOrPut(name) { establish(name, gate) }
                    } }
                    return established.runOnReady(block)
                }
                override fun runIfReady(block: suspend RimeApi.() -> Unit) {
                    if (gate.isReady) lifecycleScope.launch {
                        if (gate.isReady) try { runOnReady(block) }
                        catch (_: com.osfans.trime.ime.tv.setup.TvSessionUnavailable) { }
                        catch (_: TvSessionClosed) { }
                    }
                }
                override val lifecycleScope get() = realRime.lifecycleScope
            }
            pendingTvSessions[name] = handle
            tvSessionGates[name] = gate
            handle
        }
        return lock.withLock {
            sessions.getOrPut(name) { establish(name) }.also {
                TrimeApplication.getInstance().coroutineScope.launch {
                    RimeMaintenanceMutex.withLock {
                        if (!realRime.isReady) {
                            withContext(Dispatchers.IO) { DataManager.syncInMaintenance() }
                            realRime.startInMaintenance()
                        }
                    }
                }
            }
        }
    }

    fun destroySession(name: String) {
        lock.withLock {
            tvSessionGates.remove(name)?.close()
            sessions.remove(name)
            pendingTvSessions.remove(name)
        }
        // TV keeps the prepared engine for the process lifetime: a re-created IME service must
        // have a usable dictionary within 2 s of the keyboard appearing. User dictionary writes
        // already reach LevelDB's log; process death releases everything.
        if (isTvDevice()) return
        TrimeApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            RimeMaintenanceMutex.withLock {
                val unused = lock.withLock { sessions.isEmpty() && pendingTvSessions.isEmpty() }
                if (unused) realRime.quiesceInMaintenance()
            }
        }
    }

    /**
     * Reuse a session for remote service
     */
    fun getFirstSessionOrNull() = sessions.firstNotNullOfOrNull { it.value }

    private var restartId = 0

    init {
        DeployNotification.ensureChannel()
        TrimeApplication.getInstance().coroutineScope.launch {
            realRime.messageFlow.collect {
                handleRimeMessage(it)
            }
        }
    }

    private inline fun sendNotification(
        id: Int,
        buildAction: NotificationCompat.Builder.() -> Unit,
    ) {
        val builder =
            NotificationCompat
                .Builder(appContext, DeployNotification.CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.rime_daemon))
        builder.buildAction()
        builder.build().let { notificationManager.notify(id, it) }
    }

    /**
     * Restart Rime instance to deploy while keep the session
     */
    fun restartRime(fullCheck: Boolean = false) {
        TrimeApplication.getInstance().coroutineScope.launch {
            if (isTvDevice()) {
                tvSetup.ensureReady(SetupRequest(SetupReason.ExplicitDeploy, skipImport = !fullCheck))
            } else RimeMaintenanceMutex.withLock {
                realRime.quiesceInMaintenance()
                withContext(Dispatchers.IO) { DataManager.syncInMaintenance() }
                realRime.startInMaintenance(fullCheck)
            }
        }
    }

    private suspend fun handleRimeMessage(it: RimeMessage<*>) {
        if (it is RimeMessage.DeployMessage) {
            when (it.data) {
                RimeMessage.DeployMessage.State.Start -> {
                    DeployNotification.showProgress()
                    withContext(Dispatchers.IO) { subprocess("logcat", "--clear") }
                }
                RimeMessage.DeployMessage.State.Success -> {
                    DeployNotification.showSuccess()
                }
                RimeMessage.DeployMessage.State.Failure -> {
                    val intent =
                        Intent(appContext, LogActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            val log =
                                subprocess("logcat", "-v", "brief", "-s", "rime.trime:W", "-d")
                                    .readText()
                            putExtra(LogActivity.FROM_DEPLOY, true)
                            putExtra(LogActivity.DEPLOY_FAILURE_TRACE, log)
                        }
                    val pendingIntent =
                        PendingIntent.getActivity(
                            appContext,
                            0,
                            intent,
                            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
                        )
                    DeployNotification.showFailure(pendingIntent)
                }
            }
        }
    }
}
