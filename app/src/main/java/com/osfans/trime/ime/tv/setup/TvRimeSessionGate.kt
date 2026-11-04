package com.osfans.trime.ime.tv.setup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

class TvSessionUnavailable(val setupState: TvRimeSetupState, cause: Throwable? = null) : IllegalStateException("TV setup is not ready: $setupState", cause)
class TvSessionClosed : IllegalStateException("TV session has been destroyed")

/** One preparation per handle. Terminal failure/restoration and destruction always finish waiters. */
class TvRimeSessionGate(
    private val state: StateFlow<TvRimeSetupState>,
    scope: CoroutineScope,
    prepare: suspend () -> TvRimeSetupState,
    private val engineReady: () -> Boolean,
) {
    private val alive = MutableStateFlow(true)
    private val closed = CompletableDeferred<Unit>()
    private val mutableFailure = MutableStateFlow<TvRimeSetupState.Failed?>(null)
    val preparationFailure = mutableFailure.asStateFlow()
    @Volatile private var preparationCause: Throwable? = null
    private val preparation = CompletableDeferred<TvRimeSetupState>()
    private fun failPreparation(code: String, cause: Throwable) {
        preparationCause = cause
        val stage = (state.value as? TvRimeSetupState.Working)?.stage ?: SetupStage.StoragePreparing
        val failed = TvRimeSetupState.Failed(SetupFailure(stage, code, true, null))
        mutableFailure.value = failed
        preparation.complete(failed)
    }
    init {
        val task = scope.launch {
            try {
                val result = prepare()
                // A prepare implementation may cancel its own job and return without suspending.
                currentCoroutineContext().ensureActive()
                preparation.complete(result)
            } catch (e: CancellationException) {
                if (scope.isActive) failPreparation("SESSION_PREPARATION_CANCELLED", e)
                else { preparation.cancel(e); throw e }
            } catch (e: Throwable) {
                scope.coroutineContext.ensureActive()
                failPreparation("SESSION_PREPARATION_FAILED", e)
            }
        }
        task.invokeOnCompletion { cause ->
            // Cancellation before launch never enters the try/catch above.
            if (!preparation.isCompleted) {
                if (scope.isActive && cause != null) failPreparation("SESSION_PREPARATION_CANCELLED", cause)
                else preparation.cancel(CancellationException("TV preparation scope stopped", cause))
            }
        }
    }

    val isReady get() = alive.value && preparation.isCompleted && !preparation.isCancelled &&
        mutableFailure.value == null && state.value is TvRimeSetupState.Ready && engineReady()
    fun checkReady() {
        if (!alive.value) throw TvSessionClosed()
        if (!isReady) throw TvSessionUnavailable(mutableFailure.value ?: state.value, preparationCause)
    }

    suspend fun awaitReady() {
        currentCoroutineContext().ensureActive()
        select<Unit> {
            closed.onAwait { throw TvSessionClosed() }
            preparation.onAwait { }
        }
        currentCoroutineContext().ensureActive()
        if (!alive.value) throw TvSessionClosed()
        mutableFailure.value?.let { throw TvSessionUnavailable(it, preparationCause) }
        val terminal = combine(state, alive) { current, active -> current to active }
            .first { (current, active) -> !active || current !is TvRimeSetupState.Working }
        if (!terminal.second) throw TvSessionClosed()
        checkReady()
    }

    fun close() { alive.value = false; closed.complete(Unit) }
}
