// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.candidates

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CandidateVersion(val editorRevision: Long, val compositionRevision: Long, val layoutRevision: Long)
data class CandidateRequest(val version: CandidateVersion, val requestId: Long)
interface TvCandidateSource {
    suspend fun fetch(startIndex: Int, limit: Int, request: CandidateRequest): List<MeasuredCandidate>
    suspend fun select(globalIndex: Int, request: CandidateRequest): Boolean
}
enum class CandidateMove { Left, Right, Down }
data class CandidateUiState(
    val line: CandidateLine?,
    val selectedGlobalIndex: Int?,
    val pending: Boolean,
    val error: String?,
    val hasPreviousPage: Boolean = false,
    val hasNextPage: Boolean = false,
)
interface TvCandidates {
    val state: StateFlow<CandidateUiState>
    fun updateLayout(availablePx: Int, paddingPx: Int, gapPx: Int, layoutRevision: Long)
    fun invalidate(version: CandidateVersion)
    fun move(direction: CandidateMove)
    fun setCandidateFocus(focused: Boolean)
    fun confirm()
}

/** Main-thread controller. Fetches, response application, and the final JNI selection share a request guard. */
class TvCandidateController(
    private val source: TvCandidateSource,
    private val scope: CoroutineScope,
    private val currentVersion: () -> CandidateVersion,
) : TvCandidates {
    private val mutableState = MutableStateFlow(CandidateUiState(null, null, false, null))
    override val state = mutableState.asStateFlow()
    @Volatile private var version = currentVersion()
    @Volatile private var requestId = 0L
    private var work: Job? = null
    private var available = 0
    private var padding = 0
    private var gap = 0
    private var layoutAnchor: Int? = null
    private val cache = LinkedHashMap<Int, MeasuredCandidate>(128, .75f, true)
    private val boundaries = LinkedHashMap<Int, Int>(64, .75f, true)
    var hasCandidateFocus = false
        private set
    val cachedCandidateCount get() = cache.size
    var cachedTextBytes = 0
        private set
    val cachedBoundaryCount get() = boundaries.size

    fun isCurrent(request: CandidateRequest): Boolean =
        request.requestId == requestId && request.version == version && version == currentVersion()

    override fun invalidate(version: CandidateVersion) {
        requestId++
        work?.cancel()
        this.version = version
        layoutAnchor = null
        clearCache()
        hasCandidateFocus = false
        mutableState.value = CandidateUiState(null, null, false, null)
    }

    override fun updateLayout(availablePx: Int, paddingPx: Int, gapPx: Int, layoutRevision: Long) {
        CandidateLinePager.validate(availablePx, paddingPx, gapPx)
        if (available == availablePx && padding == paddingPx && gap == gapPx && version.layoutRevision == layoutRevision) return
        val before = state.value
        val selected = before.selectedGlobalIndex ?: layoutAnchor
        val focused = hasCandidateFocus
        available = availablePx
        padding = paddingPx
        gap = gapPx
        invalidate(currentVersion().copy(layoutRevision = layoutRevision))
        layoutAnchor = selected
        hasCandidateFocus = focused
        if (selected != null && available > 0) {
            // Keep the existing visual focus while the replacement line is measured and fetched.
            mutableState.value = before.copy(pending = false, error = null)
            refresh(selected)
        }
    }

    private fun clearCache() {
        cache.clear()
        cachedTextBytes = 0
        boundaries.clear()
    }

    /** Called on the engine's bulk response, after the input mutation has run. */
    fun refresh(startIndex: Int = 0) {
        require(startIndex >= 0)
        if (state.value.pending || available == 0 || version != currentVersion()) return
        load { request -> forward(startIndex, request) to startIndex }
    }

    override fun setCandidateFocus(focused: Boolean) {
        hasCandidateFocus = focused && state.value.line != null
    }

    fun selectGlobalIndex(index: Int) {
        val before = state.value
        if (!before.pending && before.line?.cells?.any { it.candidate.globalIndex == index } == true) {
            mutableState.value = before.copy(selectedGlobalIndex = index)
        }
    }

    override fun move(direction: CandidateMove) {
        if (direction == CandidateMove.Down) { setCandidateFocus(false); return }
        val before = state.value
        val line = before.line ?: return
        val selected = before.selectedGlobalIndex ?: return
        if (before.pending || version != currentVersion()) return
        if (direction == CandidateMove.Right && selected + 1 < line.endExclusive) {
            mutableState.value = before.copy(selectedGlobalIndex = selected + 1)
        } else if (direction == CandidateMove.Left && selected > line.start) {
            mutableState.value = before.copy(selectedGlobalIndex = selected - 1)
        } else if (direction == CandidateMove.Right) {
            load { request -> forward(line.endExclusive, request).let { it to it?.line?.start } }
        } else if (line.start > 0) {
            load { request -> previous(line.start, request).let { it to it?.line?.endExclusive?.minus(1) } }
        }
    }

    override fun confirm() {
        val before = state.value
        val index = before.selectedGlobalIndex ?: return
        if (!hasCandidateFocus || before.pending || version != currentVersion()) return
        val request = CandidateRequest(version, ++requestId)
        mutableState.value = before.copy(pending = true, error = null)
        work = scope.launch {
            try {
                if (isCurrent(request)) {
                    val selected = source.select(index, request)
                    if (isCurrent(request)) {
                        if (selected) invalidate(version)
                        else mutableState.value = before.copy(pending = false, error = "候选选择失败，请重试")
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(request)) mutableState.value = before.copy(error = failure.message ?: "候选选择失败")
            } finally {
                if (isCurrent(request)) mutableState.value = mutableState.value.copy(pending = false)
            }
        }
    }

    private data class PageResult(val line: CandidateLine, val hasNextPage: Boolean)

    private fun load(block: suspend (CandidateRequest) -> Pair<PageResult?, Int?>) {
        val before = state.value
        val request = CandidateRequest(version, ++requestId)
        mutableState.value = before.copy(pending = true, error = null)
        work = scope.launch {
            try {
                val (page, selected) = block(request)
                if (isCurrent(request)) {
                    if (page != null) {
                        boundaries[page.line.start] = page.line.endExclusive
                        while (boundaries.size > 64) boundaries.remove(boundaries.keys.first())
                        mutableState.value = CandidateUiState(
                            page.line,
                            selected,
                            false,
                            null,
                            hasPreviousPage = page.line.start > 0,
                            hasNextPage = page.hasNextPage,
                        )
                    } else mutableState.value = before.copy(pending = false, error = null)
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(request)) mutableState.value = before.copy(pending = false, error = failure.message ?: "候选加载失败，请重试")
            }
        }
    }

    private suspend fun fetch(start: Int, limit: Int, request: CandidateRequest): List<MeasuredCandidate> {
        check(isCurrent(request))
        val items = source.fetch(start, limit.coerceIn(1, 32), request)
        if (!isCurrent(request)) throw CancellationException("stale candidate response")
        require(items.size <= limit && items.withIndex().all { (offset, item) -> item.globalIndex.toLong() == start.toLong() + offset })
        items.forEach { item ->
            val bytes = item.text.toByteArray(Charsets.UTF_8).size
            if (bytes <= 65536) {
                cache.remove(item.globalIndex)?.let { cachedTextBytes -= it.text.toByteArray(Charsets.UTF_8).size }
                cache[item.globalIndex] = item
                cachedTextBytes += bytes
                while (cache.size > 128 || cachedTextBytes > 65536) {
                    cachedTextBytes -= cache.remove(cache.keys.first())!!.text.toByteArray(Charsets.UTF_8).size
                }
            }
        }
        return items
    }

    private suspend fun forward(start: Int, request: CandidateRequest): PageResult? {
        val items = mutableListOf<MeasuredCandidate>()
        var next = start
        var used = 0L
        while (true) {
            val batch = cache[next]?.let { listOf(it) } ?: fetch(next, minOf(32L, available.toLong() + 1).toInt(), request)
            if (batch.isEmpty()) break
            for (item in batch) {
                val cost = CandidateLinePager.width(item, padding) + if (items.isEmpty()) 0 else gap.toLong()
                items.add(item) // Keep one item beyond the line to establish its boundary.
                if (items.size > 1 && used + cost > available) {
                    return CandidateLinePager.pack(start, available, items, padding, gap)?.let { PageResult(it, hasNextPage = true) }
                }
                used += cost
                next = item.globalIndex + 1
                if (used >= available) {
                    // A full line needs only one lookahead; do not enumerate the remainder.
                    val hasNext = batch.last().globalIndex > item.globalIndex ||
                        cache[next] != null ||
                        fetch(next, 1, request).isNotEmpty()
                    return CandidateLinePager.pack(start, available, items, padding, gap)?.let { PageResult(it, hasNext) }
                }
            }
        }
        return CandidateLinePager.pack(start, available, items, padding, gap)?.let { PageResult(it, hasNextPage = false) }
    }

    private suspend fun previous(end: Int, request: CandidateRequest): PageResult? {
        val known = boundaries.entries.lastOrNull { it.value == end }?.key
        if (known != null) return forward(known, request)
        val reversed = mutableListOf<MeasuredCandidate>()
        var right = end
        var used = 0L
        while (right > 0) {
            val left = maxOf(0, right - 32)
            val cached = (left until right).map { cache[it] }
            val batch = if (cached.all { it != null }) cached.filterNotNull() else fetch(left, right - left, request)
            require(batch.size == right - left)
            for (item in batch.asReversed()) {
                val cost = CandidateLinePager.width(item, padding) + if (reversed.isEmpty()) 0 else gap.toLong()
                if (reversed.isNotEmpty() && used + cost > available) {
                    return CandidateLinePager.packPrevious(end, available, reversed.asReversed(), padding, gap)
                        ?.let { PageResult(it, hasNextPage = true) }
                }
                reversed.add(item)
                used += cost
                if (used >= available) {
                    return CandidateLinePager.packPrevious(end, available, reversed.asReversed(), padding, gap)
                        ?.let { PageResult(it, hasNextPage = true) }
                }
            }
            right = left
        }
        return CandidateLinePager.packPrevious(end, available, reversed.asReversed(), padding, gap)
            ?.let { PageResult(it, hasNextPage = true) }
    }
}
