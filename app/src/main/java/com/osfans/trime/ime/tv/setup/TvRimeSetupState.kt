package com.osfans.trime.ime.tv.setup

import kotlinx.coroutines.flow.StateFlow

enum class SetupStage { StoragePreparing, Migrating, Syncing, Deploying, Verifying }
enum class SetupReason { Activity, ImeSession, Retry, ExplicitDeploy, UserSync }
data class SetupRequest(val reason: SetupReason, val skipImport: Boolean = false, val exportAfterSuccess: Boolean = false)
data class SetupFailure(val stage: SetupStage, val code: String, val retryable: Boolean, val backupId: String?)
sealed interface TvRimeSetupState {
    data class Working(val stage: SetupStage) : TvRimeSetupState
    data class Ready(val schemaId: String, val dictionaryVersion: String) : TvRimeSetupState
    data class RestoredBackup(val schemaId: String, val backupId: String) : TvRimeSetupState
    data class Failed(val error: SetupFailure) : TvRimeSetupState
}
interface TvRimeSetup {
    val state: StateFlow<TvRimeSetupState>
    suspend fun ensureReady(request: SetupRequest): TvRimeSetupState
    suspend fun restoreBackup(backupId: String): TvRimeSetupState
}
class SetupException(val code: String, val canRetry: Boolean = true, cause: Throwable? = null) : Exception(code, cause)
