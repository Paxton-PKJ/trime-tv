package com.osfans.trime.ime.tv.setup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

class TvRimeSessionGateTest : StringSpec({
    "prepare异常转换为明确Failed且后台任务不抛未处理异常" {
        coroutineScope {
            val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.Deploying))
            val cause = IllegalStateException("native startup failed unexpectedly")
            val gate = TvRimeSessionGate(state, this, { throw cause }, { true })
            val error = withTimeout(1000) { shouldThrow<TvSessionUnavailable> { gate.awaitReady() } }
            error.setupState shouldBe TvRimeSetupState.Failed(SetupFailure(SetupStage.Deploying, "SESSION_PREPARATION_FAILED", true, null))
            error.cause shouldBe cause
            gate.preparationFailure.value shouldBe error.setupState
            gate.isReady shouldBe false
            shouldThrow<TvSessionUnavailable> { gate.checkReady() }
        }
    }
    listOf("throw", "self-cancel").forEach { mode ->
        "prepare自身取消${mode}转换Failed且不取消父scope" {
            coroutineScope {
                val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
                val state = MutableStateFlow<TvRimeSetupState>(ready)
                val gate = TvRimeSessionGate(state, this, {
                    if (mode == "throw") throw CancellationException("prepare stopped")
                    currentCoroutineContext().cancel(CancellationException("prepare stopped"))
                    ready
                }, { true })
                val error = withTimeout(1000) { shouldThrow<TvSessionUnavailable> { gate.awaitReady() } }
                (error.setupState as TvRimeSetupState.Failed).error.code shouldBe "SESSION_PREPARATION_CANCELLED"
                currentCoroutineContext()[Job]!!.isActive shouldBe true
                gate.isReady shouldBe false
            }
        }
    }
    "正常父scope取消传播Cancellation而不伪造Failed" {
        coroutineScope {
            val parent = Job(currentCoroutineContext()[Job])
            val background = CoroutineScope(coroutineContext + parent)
            val started = CompletableDeferred<Unit>()
            val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
            val gate = TvRimeSessionGate(state, background, { started.complete(Unit); awaitCancellation() }, { true })
            started.await()
            parent.cancel(CancellationException("parent stopped"))
            val error = shouldThrow<CancellationException> { withTimeout(1000) { gate.awaitReady() } }
            error.message shouldBe "parent stopped"
            gate.preparationFailure.value shouldBe null
            parent.join()
        }
    }
    "取消一个调用方不取消准备也不转换为准备失败" {
        coroutineScope {
            val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
            val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
            val finish = CompletableDeferred<Unit>()
            val gate = TvRimeSessionGate(state, this, { finish.await(); state.value = ready; ready }, { true })
            val caller = async { gate.awaitReady() }
            yield(); caller.cancel(CancellationException("caller stopped"))
            shouldThrow<CancellationException> { caller.await() }
            gate.preparationFailure.value shouldBe null
            finish.complete(Unit)
            gate.awaitReady(); gate.checkReady()
        }
    }
    listOf<TvRimeSetupState>(
        TvRimeSetupState.Failed(SetupFailure(SetupStage.Deploying, "DEPLOY_FAILED", true, "backup")),
        TvRimeSetupState.RestoredBackup("luna_pinyin", "backup"),
    ).forEach { terminal ->
        "${terminal.javaClass.simpleName}结束等待且同步run与runIfReady门槛关闭" {
            coroutineScope {
                val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
                var prepareCount = 0
                val gate = TvRimeSessionGate(state, this, { prepareCount++; state.value = terminal; terminal }, { true })
                withTimeout(1000) { shouldThrow<TvSessionUnavailable> { gate.awaitReady() }.setupState shouldBe terminal }
                shouldThrow<TvSessionUnavailable> { gate.checkReady() }
                gate.isReady shouldBe false
                withTimeout(1000) { shouldThrow<TvSessionUnavailable> { gate.awaitReady() } }
                prepareCount shouldBe 1
            }
        }
    }
    "成功handle所有访问共用唯一准备任务并实查engine" {
        coroutineScope {
            val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
            val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
            var count = 0; var engine = true
            val gate = TvRimeSessionGate(state, this, { count++; state.value = ready; ready }, { engine })
            gate.awaitReady(); gate.awaitReady(); gate.checkReady()
            count shouldBe 1; gate.isReady shouldBe true
            engine = false
            shouldThrow<TvSessionUnavailable> { gate.checkReady() }
            gate.isReady shouldBe false
        }
    }
    "缓存Ready不能绕过新handle自己的实际准备检查" {
        coroutineScope {
            val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
            val state = MutableStateFlow<TvRimeSetupState>(ready)
            val finish = CompletableDeferred<Unit>()
            val gate = TvRimeSessionGate(state, this, { finish.await(); ready }, { true })
            shouldThrow<TvSessionUnavailable> { gate.checkReady() }
            gate.isReady shouldBe false
            finish.complete(Unit)
            gate.awaitReady(); gate.checkReady()
        }
    }
    "销毁唤醒仍在准备的等待者且迟到Ready不能复活handle" {
        coroutineScope {
            val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
            val state = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
            val finish = CompletableDeferred<Unit>()
            val gate = TvRimeSessionGate(state, this, { finish.await(); state.value = ready; ready }, { true })
            val waiter = async { shouldThrow<TvSessionClosed> { gate.awaitReady() } }
            yield(); gate.close()
            withTimeout(1000) { waiter.await() }
            finish.complete(Unit); yield()
            shouldThrow<TvSessionClosed> { gate.checkReady() }
            withTimeout(1000) { shouldThrow<TvSessionClosed> { gate.awaitReady() } }
            gate.isReady shouldBe false
        }
    }
    "已成功准备后维护失败终止新等待显式Retry成功可恢复同一活handle" {
        coroutineScope {
            val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
            val state = MutableStateFlow<TvRimeSetupState>(ready)
            val gate = TvRimeSessionGate(state, this, { ready }, { true })
            gate.awaitReady()
            state.value = TvRimeSetupState.Working(SetupStage.Deploying)
            val waiter = async { shouldThrow<TvSessionUnavailable> { gate.awaitReady() } }
            yield()
            state.value = TvRimeSetupState.Failed(SetupFailure(SetupStage.Deploying, "FAILED", true, null))
            withTimeout(1000) { waiter.await() }
            state.value = ready
            gate.awaitReady(); gate.checkReady()
        }
    }
})
