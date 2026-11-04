// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.candidates

import com.osfans.trime.core.selectCandidateOnDispatcher
import io.kotest.core.spec.style.StringSpec
import kotlinx.coroutines.*
import org.junit.Assert.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class TvCandidateDispatchGuardTest : StringSpec({
    for (change in listOf("editor", "composition", "layout", "request", "none")) {
        "queued JNI confirmation rechecks $change after the Rime dispatcher is released" {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val version = AtomicReference(CandidateVersion(1, 1, 1))
                val entered = CountDownLatch(1)
                val release = CountDownLatch(1)
                val finished = CompletableDeferred<Unit>()
                val selections = mutableListOf<Int>()
                var responses = 0
                lateinit var controller: TvCandidateController
                val source = object : TvCandidateSource {
                    override suspend fun fetch(startIndex: Int, limit: Int, request: CandidateRequest) =
                        (startIndex until startIndex + limit).map { MeasuredCandidate(it, "word", 30) }
                    override suspend fun select(globalIndex: Int, request: CandidateRequest): Boolean =
                        // The service job outlives a cancelled controller coroutine.
                        withContext(NonCancellable) {
                            try {
                                selectCandidateOnDispatcher(dispatcher, { controller.isCurrent(request) }, {
                                    selections.add(globalIndex)
                                    true
                                }, { responses++ })
                            } finally { finished.complete(Unit) }
                        }
                }
                controller = TvCandidateController(source, scope) { version.get() }
                controller.updateLayout(100, 4, 4, 1)
                controller.refresh(35)
                controller.setCandidateFocus(true)
                val blocker = scope.launch(dispatcher) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                try {
                    assertTrue(entered.await(10, TimeUnit.SECONDS))
                    controller.confirm()
                    controller.confirm() // One press cannot enqueue another selection.
                    assertTrue(selections.isEmpty())
                    when (change) {
                        "editor" -> version.set(CandidateVersion(2, 1, 1))
                        "composition" -> version.set(CandidateVersion(1, 2, 1))
                        "layout" -> version.set(CandidateVersion(1, 1, 2))
                        "request" -> controller.invalidate(version.get())
                    }
                    release.countDown()
                    withTimeout(10000) { finished.await() }
                    blocker.join()
                    assertEquals(if (change == "none") listOf(35) else emptyList<Int>(), selections)
                    assertEquals(if (change == "none") 1 else 0, responses)
                    // This dispatch seam exposes selection/response only, never editorAction.
                } finally {
                    release.countDown()
                    scope.cancel()
                }
            }
        }
    }
})
