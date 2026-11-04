package com.osfans.trime.ime.tv.setup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

class TvRimeSetupCoordinator(
    private val backend: TvRimeSetupBackend,
    private val scope: CoroutineScope,
    private val maintenanceRunner: suspend (suspend () -> TvRimeSetupState) -> TvRimeSetupState,
) : TvRimeSetup {
    companion object {
        const val SCHEMA_ID = "tv_pinyin"
        const val DICTIONARY_VERSION = "2026-10-27"
    }
    private val mutableState = MutableStateFlow<TvRimeSetupState>(TvRimeSetupState.Working(SetupStage.StoragePreparing))
    override val state = mutableState.asStateFlow()
    private val flightLock = Mutex()
    private var preparation: Deferred<TvRimeSetupState>? = null
    private object MaintenanceKey : CoroutineContext.Key<InMaintenance>
    private class InMaintenance(val owner: TvRimeSetupCoordinator) : AbstractCoroutineContextElement(MaintenanceKey)

    private suspend fun runMaintenance(work: suspend () -> TvRimeSetupState): TvRimeSetupState = maintenanceRunner {
        withContext(InMaintenance(this@TvRimeSetupCoordinator)) { work() }
    }

    override suspend fun ensureReady(request: SetupRequest): TvRimeSetupState {
        check(currentCoroutineContext()[MaintenanceKey]?.owner !== this) { "TV setup maintenance is not reentrant" }
        require(!request.skipImport || request.reason == SetupReason.ExplicitDeploy) { "skipImport requires ExplicitDeploy" }
        val coalescible = request.reason in setOf(SetupReason.Activity, SetupReason.ImeSession) && !request.exportAfterSuccess
        // Engine shutdown cancels its lifecycle scope. Maintenance must outlive that caller.
        if (!coalescible) return scope.async { runMaintenance { execute(request) } }.await()
        val flight = flightLock.withLock {
            preparation?.takeUnless { it.isCompleted } ?: scope.async(start = CoroutineStart.LAZY) {
                runMaintenance { execute(request) }
            }.also { preparation = it; it.start() }
        }
        return flight.await()
    }

    private fun stage(stage: SetupStage) { mutableState.value = TvRimeSetupState.Working(stage) }

    private suspend fun execute(request: SetupRequest): TvRimeSetupState {
        var currentStage = SetupStage.StoragePreparing
        var backupId: String? = null
        fun at(value: SetupStage) { currentStage = value; stage(value) }
        try {
            val restored = if (request.reason == SetupReason.Retry) null else backend.restoredBackup()
            if (restored != null && request.reason != SetupReason.Retry) {
                // Explicit maintenance must not silently migrate a restored installation either.
                return restored.also { mutableState.value = it }
            }
            val automatic = request.reason in setOf(SetupReason.Activity, SetupReason.ImeSession)
            val runtimeReady = mutableState.value !is TvRimeSetupState.Failed && backend.isTvRuntimeReady(DICTIONARY_VERSION)
            if (automatic && runtimeReady) return ready()
            at(SetupStage.StoragePreparing)
            backend.prepareStorage()
            if (request.reason == SetupReason.Retry) backend.beginExplicitRetry()

            suspend fun verify() {
                at(SetupStage.Verifying)
                if (!backend.verifyTvSchema()) throw SetupException("TV_SCHEMA_INVALID")
                if (!backend.isTvRuntimeReady(DICTIONARY_VERSION)) throw SetupException("TV_RUNTIME_INVALID")
                backend.markVerified()
            }
            suspend fun prepare(skipImport: Boolean) {
                backend.quiesceAndFlush()
                at(SetupStage.Syncing)
                // Once a transaction has a manifest, its imported source is fixed. Re-importing
                // would overwrite the exact config/databases being resumed from that manifest.
                if (!skipImport && backend.pendingMigrationPhase() == null) backend.importExternalToLocalIfConfigured()
                at(SetupStage.Migrating)
                backupId = backend.backupAndMigrate()
                at(SetupStage.Syncing)
                backend.syncManagedAssets()
                at(SetupStage.Deploying)
                backend.deployAndSelectTvSchema()
                verify()
            }

            if (request.reason == SetupReason.UserSync) {
                if (!runtimeReady) prepare(skipImport = false)
                // Preparation never consumes this request's own user-sync semantics.
                at(SetupStage.Syncing)
                backend.importExternalToLocalIfConfigured()
                if (!backend.syncUserDataAndAwait()) throw SetupException("USER_SYNC_FAILED")
                verify()
            } else {
                prepare(skipImport = request.skipImport)
            }
            if (request.exportAfterSuccess && !backend.exportExternalIfConfigured()) throw SetupException("EXTERNAL_EXPORT_FAILED")
            if (request.reason == SetupReason.Retry) backend.clearRestoredBackup()
            return ready()
        } catch (e: CancellationException) {
            mutableState.value = TvRimeSetupState.Failed(SetupFailure(currentStage, "INTERRUPTED", true, backupId))
            throw e
        } catch (e: Exception) {
            return TvRimeSetupState.Failed(
                SetupFailure(currentStage, (e as? SetupException)?.code ?: "${currentStage.name.uppercase()}_FAILED",
                    (e as? SetupException)?.canRetry ?: true, backupId ?: runCatching { backend.currentBackupId() }.getOrNull()),
            ).also { mutableState.value = it }
        }
    }

    private fun ready(): TvRimeSetupState.Ready = TvRimeSetupState.Ready(SCHEMA_ID, DICTIONARY_VERSION).also { mutableState.value = it }

    override suspend fun restoreBackup(backupId: String): TvRimeSetupState {
        check(currentCoroutineContext()[MaintenanceKey]?.owner !== this) { "TV setup maintenance is not reentrant" }
        return scope.async { runMaintenance {
        stage(SetupStage.Migrating)
        try {
            backend.quiesceAndFlush()
            backend.restore(backupId)
            val schema = backend.verifyRestoredBackup(backupId) ?: throw SetupException("BACKUP_VERIFICATION_FAILED")
            TvRimeSetupState.RestoredBackup(schema, backupId).also { mutableState.value = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TvRimeSetupState.Failed(SetupFailure(SetupStage.Migrating,
                (e as? SetupException)?.code ?: "RESTORE_FAILED", true, backupId)).also { mutableState.value = it }
        }
        } }.await()
    }
}
