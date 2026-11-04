// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** The guard and native call must execute together, after any queued Rime work. */
internal suspend fun selectCandidateOnDispatcher(
    dispatcher: CoroutineDispatcher,
    isCurrent: () -> Boolean,
    select: () -> Boolean,
    respond: () -> Unit,
): Boolean = withContext(dispatcher) {
    // No suspension between the final version check and JNI. A queued confirmation
    // must observe invalidations published while it waited for the Rime dispatcher.
    if (!isCurrent()) false else select().also { respond() }
}
