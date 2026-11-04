// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/** Uses the existing JUnit dependency and framework Instrumentation; no production or test SDK dependency. */
class TvSetupTestRunner : Instrumentation() {
    private var arguments = Bundle()
    override fun onCreate(arguments: Bundle?) {
        this.arguments = arguments ?: Bundle()
        super.onCreate(arguments)
        start()
    }
    override fun onStart() {
        current = this
        try {
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            runTests()
        } catch (error: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("shortMsg", error.toString())
                putString(REPORT_KEY_STREAMRESULT, error.stackTraceToString())
            })
        }
    }
    private fun runTests() {
        val testClass = when (arguments.getString("class")?.substringBefore('#')) {
            null, "", TvSetupNavigationTest::class.java.name -> TvSetupNavigationTest::class.java
            TvFreshLifecycleTest::class.java.name -> TvFreshLifecycleTest::class.java
            TvKeyboardUsableTest::class.java.name -> TvKeyboardUsableTest::class.java
            else -> error("Unknown test class")
        }
        val selection = arguments.getString("method")?.takeIf { it.isNotBlank() }
            ?: arguments.getString("class")?.substringAfter('#', "")?.takeIf { it.isNotBlank() }
        require(selection == null || testClass.methods.any { it.name == selection && it.isAnnotationPresent(org.junit.Test::class.java) }) { "Unknown test method: $selection" }
        val request = if (selection == null) Request.aClass(testClass) else Request.method(testClass, selection)
        var index = 0
        var failed = false
        val core = JUnitCore()
        fun report(description: Description, code: Int, trace: String? = null) {
            sendStatus(code, Bundle().apply {
                putString("id", TvSetupTestRunner::class.java.name)
                putString("class", description.className)
                putString("test", description.methodName)
                putInt("current", index)
                putInt("numtests", request.runner.testCount())
                trace?.let { putString("stack", it) }
            })
        }
        core.addListener(object : RunListener() {
            override fun testStarted(description: Description) { index++; failed = false; report(description, 1) }
            override fun testFailure(failure: Failure) { failed = true; report(failure.description, -2, failure.trace) }
            override fun testFinished(description: Description) { if (!failed) report(description, 0) }
        })
        val result = core.run(request)
        finish(if (result.wasSuccessful()) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
            putString(REPORT_KEY_STREAMRESULT, "\nTests run: ${result.runCount}, failures: ${result.failureCount}\n" + result.failures.joinToString("\n") { it.trace })
        })
    }
    companion object {
        lateinit var current: Instrumentation
            private set
    }
}
