package com.osfans.trime.ime.tv.setup

import com.osfans.trime.core.RimeMaintenanceMutex
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield

private class FakeSetupBackend : TvRimeSetupBackend {
    val log = mutableListOf<String>()
    var deployCount = 0
    var syncCount = 0
    var exportCount = 0
    var importCount = 0
    var runtimeReady = false
    var schema = "tv_pinyin"
    var version = TvRimeSetupCoordinator.DICTIONARY_VERSION
    var verify = true
    var failDeploy = false
    var failImport = false
    var syncOk = true
    var exportOk = true
    var gate: CompletableDeferred<Unit>? = null
    var restored: TvRimeSetupState.RestoredBackup? = null
    var retryingRestored = false
    var flushHook: (() -> Unit)? = null
    var maintenanceHook: (suspend () -> Unit)? = null
    override suspend fun prepareStorage() { log += "storage"; gate?.await() }
    override suspend fun quiesceAndFlush() { log += "flush"; flushHook?.invoke(); maintenanceHook?.invoke() }
    override suspend fun backupAndMigrate(): String? { log += "backup"; return "backup-1" }
    override suspend fun syncManagedAssets() { log += "assets" }
    override suspend fun importExternalToLocalIfConfigured() {
        log += "import"; importCount++
        if (failImport) throw SetupException("EXTERNAL_IMPORT_FAILED")
    }
    override suspend fun deployAndSelectTvSchema() {
        log += "deploy"; deployCount++
        if (failDeploy) throw SetupException("DEPLOY_FAILED")
        runtimeReady = true; schema = "tv_pinyin"; version = TvRimeSetupCoordinator.DICTIONARY_VERSION
    }
    override suspend fun syncUserDataAndAwait(): Boolean { log += "userSync"; syncCount++; return syncOk }
    override suspend fun exportExternalIfConfigured(): Boolean { log += "export"; exportCount++; return exportOk }
    override suspend fun isTvRuntimeReady(dictionaryVersion: String): Boolean = runtimeReady && schema == "tv_pinyin" && version == dictionaryVersion
    override suspend fun verifyTvSchema(): Boolean { log += "verify"; return verify }
    override suspend fun restore(backupId: String) { log += "restore"; restored = TvRimeSetupState.RestoredBackup("luna_pinyin", backupId) }
    override suspend fun verifyRestoredBackup(backupId: String): String? { log += "verifyRestore"; return "luna_pinyin" }
    override suspend fun restoredBackup(): TvRimeSetupState.RestoredBackup? {
        if (retryingRestored) throw SetupException("RESTORED_RETRY_FAILED")
        return restored
    }
    override suspend fun beginExplicitRetry() { if (restored != null) retryingRestored = true }
    override suspend fun clearRestoredBackup() { restored = null; retryingRestored = false }
}

class TvRimeSetupCoordinatorTest : StringSpec({
    "Activity和IME并发只部署一次且先导入后备份" {
        coroutineScope {
            val backend = FakeSetupBackend().apply { gate = CompletableDeferred() }
            val setup = TvRimeSetupCoordinator(backend, this) { work -> RimeMaintenanceMutex.withLock { work() } }
            val a = async { setup.ensureReady(SetupRequest(SetupReason.Activity)) }
            val b = async { setup.ensureReady(SetupRequest(SetupReason.ImeSession)) }
            yield(); backend.gate!!.complete(Unit)
            a.await() shouldBe b.await()
            backend.deployCount shouldBe 1
            backend.log shouldBe listOf("storage", "flush", "import", "backup", "assets", "deploy", "verify")
        }
    }
    "verifyTvSchema失败必须Failed且不能保留旧Ready" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.Activity)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.verify = false
            s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy)).shouldBeInstanceOf<TvRimeSetupState.Failed>().error.code shouldBe "TV_SCHEMA_INVALID"
            s.state.value.shouldBeInstanceOf<TvRimeSetupState.Failed>()
        }
    }
    listOf("stopped", "schema", "version").forEach { change ->
        "Ready快速路径实际检查$change" {
            coroutineScope {
                val b = FakeSetupBackend()
                val s = TvRimeSetupCoordinator(b, this) { it() }
                s.ensureReady(SetupRequest(SetupReason.Activity))
                s.ensureReady(SetupRequest(SetupReason.ImeSession))
                b.deployCount shouldBe 1
                when (change) { "stopped" -> b.runtimeReady = false; "schema" -> b.schema = "luna_pinyin"; else -> b.version = "old" }
                s.ensureReady(SetupRequest(SetupReason.ImeSession)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
                b.deployCount shouldBe 2
            }
        }
    }
    "部署失败后即使backend旧runtime仍Ready也重新准备" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.Activity))
            b.failDeploy = true
            s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy)).shouldBeInstanceOf<TvRimeSetupState.Failed>()
            b.failDeploy = false
            s.ensureReady(SetupRequest(SetupReason.Activity)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.deployCount shouldBe 3
        }
    }
    "恢复持久化状态保持非Ready只有Retry再次迁移" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            val result = s.restoreBackup("backup-1")
            result shouldBe TvRimeSetupState.RestoredBackup("luna_pinyin", "backup-1")
            b.log shouldBe listOf("flush", "restore", "verifyRestore")
            val restarted = TvRimeSetupCoordinator(b, this) { it() }
            restarted.ensureReady(SetupRequest(SetupReason.Activity)) shouldBe result
            restarted.ensureReady(SetupRequest(SetupReason.ImeSession)) shouldBe result
            b.deployCount shouldBe 0
            restarted.ensureReady(SetupRequest(SetupReason.Retry)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.deployCount shouldBe 1
        }
    }
    "准备并发UserSync仍执行一次用户同步与成功导出" {
        coroutineScope {
            val mutex = Mutex()
            val b = FakeSetupBackend().apply { gate = CompletableDeferred() }
            val s = TvRimeSetupCoordinator(b, this) { work -> mutex.withLock { work() } }
            val a = async { s.ensureReady(SetupRequest(SetupReason.Activity)) }
            yield()
            val sync = async { s.ensureReady(SetupRequest(SetupReason.UserSync, exportAfterSuccess = true)) }
            b.gate!!.complete(Unit)
            a.await().shouldBeInstanceOf<TvRimeSetupState.Ready>()
            sync.await().shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.syncCount shouldBe 1; b.exportCount shouldBe 1
            b.deployCount shouldBe 1
            b.log.count { it == "backup" } shouldBe 1
            b.log.takeLast(3) shouldBe listOf("userSync", "verify", "export")
        }
    }
    "Ready后的UserSync只导入同步验证导出不重新迁移部署" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.Activity))
            b.log.clear()
            s.ensureReady(SetupRequest(SetupReason.UserSync, exportAfterSuccess = true)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.log shouldBe listOf("storage", "import", "userSync", "verify", "export")
            b.deployCount shouldBe 1
            b.syncCount shouldBe 1
        }
    }
    "恢复后的Retry失败重启仍阻止Activity和IME自动迁移且不谎报Restored" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.restoreBackup("backup-1")
            b.failDeploy = true
            s.ensureReady(SetupRequest(SetupReason.Retry)).shouldBeInstanceOf<TvRimeSetupState.Failed>()
            b.retryingRestored shouldBe true
            val count = b.deployCount
            val restarted = TvRimeSetupCoordinator(b, this) { it() }
            listOf(SetupReason.Activity, SetupReason.ImeSession).forEach { reason ->
                restarted.ensureReady(SetupRequest(reason)).shouldBeInstanceOf<TvRimeSetupState.Failed>().error.code shouldBe "RESTORED_RETRY_FAILED"
            }
            b.deployCount shouldBe count
            b.failDeploy = false
            restarted.ensureReady(SetupRequest(SetupReason.Retry)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.retryingRestored shouldBe false
            b.restored shouldBe null
        }
    }
    "不同skipImport显式部署串行各自执行" {
        coroutineScope {
            val mutex = Mutex()
            val b = FakeSetupBackend().apply { gate = CompletableDeferred() }
            val s = TvRimeSetupCoordinator(b, this) { work -> mutex.withLock { work() } }
            val first = async { s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy, skipImport = true)) }
            yield()
            val second = async { s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy)) }
            b.gate!!.complete(Unit)
            first.await(); second.await()
            b.deployCount shouldBe 2; b.importCount shouldBe 1
            b.log.indexOf("import") shouldBe 8
        }
    }
    "UserSync失败无导出" {
        coroutineScope {
            val b = FakeSetupBackend().apply { syncOk = false }
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.UserSync, exportAfterSuccess = true)).shouldBeInstanceOf<TvRimeSetupState.Failed>().error.code shouldBe "USER_SYNC_FAILED"
            b.exportCount shouldBe 0
        }
    }
    "外部导入失败不迁移不用户同步不导出" {
        coroutineScope {
            val b = FakeSetupBackend().apply { failImport = true }
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.UserSync, exportAfterSuccess = true)).shouldBeInstanceOf<TvRimeSetupState.Failed>().error.code shouldBe "EXTERNAL_IMPORT_FAILED"
            b.log shouldBe listOf("storage", "flush", "import")
            b.syncCount shouldBe 0; b.exportCount shouldBe 0
        }
    }
    "导出失败明确Failed直接用户同步不隐含导出" {
        coroutineScope {
            val b = FakeSetupBackend().apply { exportOk = false }
            val s = TvRimeSetupCoordinator(b, this) { it() }
            s.ensureReady(SetupRequest(SetupReason.UserSync)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.exportCount shouldBe 0
            s.ensureReady(SetupRequest(SetupReason.UserSync, exportAfterSuccess = true)).shouldBeInstanceOf<TvRimeSetupState.Failed>().error.code shouldBe "EXTERNAL_EXPORT_FAILED"
        }
    }
    "skipImport仅显式部署允许且维护锁拒绝重入" {
        coroutineScope {
            val s = TvRimeSetupCoordinator(FakeSetupBackend(), this) { it() }
            shouldThrow<IllegalArgumentException> { s.ensureReady(SetupRequest(SetupReason.UserSync, skipImport = true)) }
            shouldThrow<IllegalStateException> { RimeMaintenanceMutex.withLock { RimeMaintenanceMutex.withLock { } } }
        }
    }
    "停止engine取消调用方不取消显式维护事务" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { it() }
            val caller = launch(start = CoroutineStart.LAZY) { s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy)) }
            b.flushHook = { caller.cancel() }
            caller.start(); caller.join()
            b.deployCount shouldBe 1
            s.state.value.shouldBeInstanceOf<TvRimeSetupState.Ready>()
        }
    }
    "backend反向进入coordinator被拒绝不会自等待" {
        coroutineScope {
            val b = FakeSetupBackend()
            val s = TvRimeSetupCoordinator(b, this) { work -> RimeMaintenanceMutex.withLock { work() } }
            b.maintenanceHook = { shouldThrow<IllegalStateException> { s.ensureReady(SetupRequest(SetupReason.ExplicitDeploy)) } }
            s.ensureReady(SetupRequest(SetupReason.Activity)).shouldBeInstanceOf<TvRimeSetupState.Ready>()
            b.deployCount shouldBe 1
        }
    }
})
