// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.candidates

import io.kotest.core.spec.style.StringSpec
import kotlinx.coroutines.*
import org.junit.Assert.*

private class CandidateSource : TvCandidateSource {
    val reads = mutableListOf<Pair<Int, Int>>()
    val selections = mutableListOf<Int>()
    var gate: CompletableDeferred<Unit>? = null
    var fail = false
    var total = 200000
    var text = "词"
    var selectionGate: CompletableDeferred<Unit>? = null
    var requestIsCurrent: (CandidateRequest) -> Boolean = { true }
    val requests = mutableListOf<CandidateRequest>()
    override suspend fun fetch(startIndex: Int, limit: Int, request: CandidateRequest): List<MeasuredCandidate> {
        reads.add(startIndex to limit)
        requests.add(request)
        gate?.await()
        if (fail) error("retry")
        return (startIndex until minOf(total, startIndex + limit)).map { MeasuredCandidate(it, text, 30) }
    }
    override suspend fun select(globalIndex: Int, request: CandidateRequest): Boolean {
        selectionGate?.await()
        if (!requestIsCurrent(request)) return false
        selections.add(globalIndex)
        return true
    }
}

class TvCandidateControllerTest : StringSpec({
    "boundary repeats are single flight and down does not restore focus" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var version = CandidateVersion(1, 1, 1)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { version }
        controller.updateLayout(100, 4, 4, 1)
        controller.invalidate(version)
        controller.refresh()
        controller.setCandidateFocus(true)
        repeat(29) { controller.move(CandidateMove.Right) }
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        repeat(10) { controller.move(CandidateMove.Right) }
        assertEquals(2, source.reads.size)
        assertTrue(controller.state.value.pending)
        controller.move(CandidateMove.Down)
        gate.complete(Unit)
        assertFalse(controller.hasCandidateFocus)
        assertEquals(30, controller.state.value.selectedGlobalIndex)
        scope.cancel()
    }
    "zero layout never requests candidates" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.refresh()
        assertTrue(source.reads.isEmpty())
        scope.cancel()
    }
    "all three revisions reject late responses and stale confirms" {
        for (changed in listOf(CandidateVersion(2, 1, 1), CandidateVersion(1, 2, 1), CandidateVersion(1, 1, 2))) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            var version = CandidateVersion(1, 1, 1)
            val source = CandidateSource()
            val controller = TvCandidateController(source, scope) { version }
            controller.updateLayout(100, 4, 4, 1)
            controller.refresh()
            controller.setCandidateFocus(true)
            repeat(29) { controller.move(CandidateMove.Right) }
            val before = controller.state.value.line
            source.gate = CompletableDeferred()
            controller.move(CandidateMove.Right)
            version = changed
            source.gate!!.complete(Unit)
            assertEquals(before, controller.state.value.line)
            controller.confirm()
            assertTrue(source.selections.isEmpty())
            scope.cancel()
        }
    }
    "global index 35 is selected exactly once without an editor action" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh(35)
        controller.setCandidateFocus(true)
        controller.confirm()
        controller.confirm()
        assertEquals(listOf(35), source.selections)
        scope.cancel()
    }
    "queued confirmation rechecks the current request immediately before selection" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var version = CandidateVersion(1, 1, 1)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { version }
        source.requestIsCurrent = controller::isCurrent
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh(35)
        controller.setCandidateFocus(true)
        source.selectionGate = CompletableDeferred()
        controller.confirm()
        version = version.copy(compositionRevision = 2)
        source.selectionGate!!.complete(Unit)
        assertTrue(source.selections.isEmpty())
        scope.cancel()
    }
    "deep previous pages fetch only one adjacent 32 item window independent of depth" {
        for (depth in listOf(1000, 100000)) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val source = CandidateSource()
            val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
            controller.updateLayout(100, 4, 4, 1)
            controller.refresh(depth)
            source.reads.clear()
            controller.move(CandidateMove.Left)
            assertEquals(listOf(depth - 32 to 32), source.reads)
            assertEquals(depth - 2, controller.state.value.line!!.start)
            assertEquals(depth, controller.state.value.line!!.endExclusive)
            assertEquals(depth - 1, controller.state.value.selectedGlobalIndex)
            scope.cancel()
        }
    }
    "cached page boundaries give identical intervals through 100 round trips" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh()
        val first = controller.state.value.line
        repeat(100) {
            controller.move(CandidateMove.Right)
            controller.move(CandidateMove.Right)
            assertEquals(2, controller.state.value.line!!.start)
            controller.move(CandidateMove.Left)
            assertEquals(first, controller.state.value.line)
            controller.move(CandidateMove.Left)
        }
        assertEquals(1, source.reads.size)
        scope.cancel()
    }
    "layout rebuild retains the selected global candidate and clears historical boundaries" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var version = CandidateVersion(1, 1, 1)
        val source = CandidateSource()
        val controller = TvCandidateController(source, scope) { version }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh(35)
        controller.move(CandidateMove.Right)
        version = version.copy(layoutRevision = 2)
        controller.updateLayout(160, 4, 4, 2)
        assertEquals(36, controller.state.value.selectedGlobalIndex)
        assertEquals(36, controller.state.value.line!!.start)
        assertEquals(1, controller.cachedBoundaryCount)
        assertTrue(source.requests.last().requestId > source.requests.first().requestId)
        scope.cancel()
    }
    "empty next pages and failures preserve the line and errors allow a retry" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource().apply { total = 32 }
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh(30)
        controller.move(CandidateMove.Right)
        val before = controller.state.value.line
        repeat(3) { controller.move(CandidateMove.Right) }
        assertEquals(before, controller.state.value.line)
        assertEquals(31, controller.state.value.selectedGlobalIndex)
        source.fail = true
        controller.move(CandidateMove.Right)
        assertNotNull(controller.state.value.error)
        assertEquals(before, controller.state.value.line)
        source.fail = false
        source.total = 34
        controller.move(CandidateMove.Right)
        assertNull(controller.state.value.error)
        assertEquals(32, controller.state.value.line!!.start)
        scope.cancel()
    }
    "candidate and boundary caches remain bounded after eviction with continuous navigation" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource().apply { text = "词".repeat(500) }
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh()
        repeat(400) { controller.move(CandidateMove.Right) }
        assertTrue(controller.cachedCandidateCount <= 128)
        assertTrue(controller.cachedTextBytes <= 65536)
        assertTrue(controller.cachedBoundaryCount <= 64)
        repeat(300) { controller.move(CandidateMove.Left) }
        assertEquals(100, controller.state.value.selectedGlobalIndex)
        assertTrue(source.reads.all { it.second <= 32 })
        scope.cancel()
    }
    "an oversized word is displayed without being retained in the text cache" {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = CandidateSource().apply { text = "词".repeat(30000) }
        val controller = TvCandidateController(source, scope) { CandidateVersion(1, 1, 1) }
        controller.updateLayout(100, 4, 4, 1)
        controller.refresh()
        assertNotNull(controller.state.value.line)
        assertEquals(0, controller.cachedCandidateCount)
        assertEquals(0, controller.cachedTextBytes)
        scope.cancel()
    }
})
