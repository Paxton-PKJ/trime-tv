// SPDX-FileCopyrightText: 2015 - 2025 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object RimeMaintenanceMutex {
    private val mutex = Mutex()

    private object HeldKey : CoroutineContext.Key<Held>
    private class Held : AbstractCoroutineContextElement(HeldKey)

    suspend fun <T> withLock(block: suspend () -> T): T {
        check(currentCoroutineContext()[HeldKey] == null) { "Rime maintenance lock is not reentrant; use an internal phase" }
        return mutex.withLock { withContext(Held()) { block() } }
    }
}
