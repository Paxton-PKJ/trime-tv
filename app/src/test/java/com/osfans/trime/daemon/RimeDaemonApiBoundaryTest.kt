// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.daemon

import com.osfans.trime.core.RimeApi
import io.kotest.core.spec.style.StringSpec
import org.junit.Assert.assertTrue
import java.lang.reflect.Modifier

class RimeDaemonApiBoundaryTest : StringSpec({
    "the actual daemon proxy implements every abstract RimeApi method without initializing native Rime" {
        // Load the real generated proxy, not a second test-only delegation class.
        // initialize=false avoids RimeDaemon's Android/native singleton setup.
        val proxy = Class.forName(
            "com.osfans.trime.daemon.RimeDaemon\$rimeImpl\$2\$1",
            false,
            RimeApi::class.java.classLoader,
        )
        val required = RimeApi::class.java.methods.filter { Modifier.isAbstract(it.modifiers) }
        assertTrue("The API contract must contain the guarded selection method", required.any { it.name == "selectCandidateIfCurrent" })
        val missing = required.filter { method ->
            val implementation = proxy.getMethod(method.name, *method.parameterTypes)
            Modifier.isAbstract(implementation.modifiers) || implementation.declaringClass == RimeApi::class.java
        }
        assertTrue("Daemon proxy has missing API implementations: ${missing.map { it.name }}", missing.isEmpty())
    }
})
