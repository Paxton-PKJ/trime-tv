// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.preference.PreferenceManager
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.ui.TvInputView
import com.osfans.trime.ime.tv.setup.SetupReason
import com.osfans.trime.ime.tv.setup.TvRimeSetupCoordinator
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ime.tv.setup.TvSessionUnavailable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/** Destructive only to an explicitly isolated, previously absent fresh test package. */
class TvFreshLifecycleTest {
    @Test fun testFirstImeSessionPreparationAndMainResponsiveness() = runFresh(viewOnly = false)
    @Test fun testFirstImeViewBeforeResourcesReady() = runFresh(viewOnly = true)
    /** Run after the fresh test in a new process: the everyday cold start (boot, process death). */
    @Test fun testSteadyColdStartPreparation() = runFresh(viewOnly = false, steady = true)

    private fun runFresh(viewOnly: Boolean, steady: Boolean = false) = runBlocking {
        val instrumentation = TvSetupTestRunner.current
        // Framework starts the instrumentation thread before Application.onCreate completes.
        instrumentation.waitForIdleSync()
        val context = instrumentation.targetContext
        require(context.packageName == "io.github.paxtonpkj.trime.tv.m4fresh.debug")
        val output = File(context.getExternalFilesDir(null), "m4-fresh").apply { mkdirs() }
        val result = JSONObject().put("package", context.packageName).put("clock", "elapsedRealtimeNanos").put("scope", if (viewOnly) "first-ime-view-and-gates" else if (steady) "steady-cold-start" else "full-fresh-deployment")
        val events = Collections.synchronizedList(mutableListOf<JSONObject>())
        val latencies = Collections.synchronizedList(mutableListOf<JSONObject>())
        val sampling = AtomicBoolean(true)
        val main = Handler(Looper.getMainLooper())
        val sampler = Thread {
            while (sampling.get()) {
                val enqueued = SystemClock.elapsedRealtimeNanos()
                main.post { latencies.add(JSONObject().put("enqueueNs", enqueued).put("executeNs", SystemClock.elapsedRealtimeNanos())) }
                SystemClock.sleep(100)
            }
        }.apply { name = "m4-main-enqueue-sampler"; start() }
        val observers = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var settings: TvSettingsActivity? = null
        var created = false
        try {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val setupPrefs = context.getSharedPreferences("tv_rime_setup", Context.MODE_PRIVATE)
            val shared = DataManager.sharedDataDir
            val user = DataManager.userDataDir
            val configured = prefs.contains(AppPrefs.Profile.DATA_STORAGE_MODE)
            val files = listOf(shared, user).sumOf { root -> root.walkTopDown().count { it.isFile } }
            val authorizations = context.contentResolver.persistedUriPermissions.size
            val externalUri = AppPrefs.defaultInstance().profile.externalRimeTreeUri.getValue().isNotEmpty()
            result.put("before", JSONObject().put("configuredStorage", configured).put("storageDecided", setupPrefs.getBoolean("storage_decided", false))
                .put("runtimeFiles", files).put("persistedUriPermissions", authorizations).put("externalUriConfigured", externalUri)
                .put("sharedRoot", shared.canonicalPath).put("userRoot", user.canonicalPath))
            if (steady) assertTrue("Steady run needs a completed first preparation", setupPrefs.getBoolean("storage_decided", false) && files > 0)
            else { assertFalse(configured); assertFalse(setupPrefs.getBoolean("storage_decided", false)); assertEquals(0, files) }
            assertEquals(0, authorizations); assertFalse(externalUri)
            assertTrue(shared.canonicalPath.contains("/${context.packageName}/"))
            assertTrue(user.canonicalPath.contains("/${context.packageName}/"))
            val setup = RimeDaemon.tvSetup
            val realRime = RimeDaemon::class.java.getDeclaredField("realRime\$delegate").apply { isAccessible = true }.get(RimeDaemon) as Lazy<*>
            val engine = realRime.value as Rime
            observers.launch { RimeDaemon.messageFlow.collect { message ->
                if (message is RimeMessage.DeployMessage) {
                    val event = JSONObject().put("kind", "deployMessage").put("state", message.data.toString()).put("atNs", SystemClock.elapsedRealtimeNanos())
                    events.add(event)
                    // Test-only live marker lets the host profile this package after native deployment starts.
                    File(output, "deploy-events.jsonl").appendText(event.toString() + "\n")
                }
            } }
            observers.launch { setup.state.collect { events.add(JSONObject().put("kind", "setup").put("state", it.toString()).put("atNs", SystemClock.elapsedRealtimeNanos())) } }
            observers.launch { engine.lifecycle.stateFlow.collect {
                events.add(JSONObject().put("kind", "engineLifecycle").put("state", it.name).put("atNs", SystemClock.elapsedRealtimeNanos())
                    .put("storageMode", prefs.getString(AppPrefs.Profile.DATA_STORAGE_MODE, null))
                    .put("storageDecided", setupPrefs.getBoolean("storage_decided", false)))
            } }
            // Enable/select the manifest's actual service and open an external editor.
            // No product Activity or test-created Rime session has requested preparation.
            val service = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SERVICES)
                .services.orEmpty().single { it.name.endsWith(".TrimeInputMethodService") }
            val imeId = android.content.ComponentName(context.packageName, service.name).flattenToString()
            fun shell(command: String) {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
            }
            result.put("firstSessionReason", SetupReason.ImeSession.name).put("firstSessionTrigger", "real manifest IME selected; external probe editor opened before any product Activity")
                .put("resolvedIme", imeId).put("firstSessionRequestNs", SystemClock.elapsedRealtimeNanos())
            shell("ime enable $imeId")
            shell("ime set $imeId")
            shell("settings put secure show_ime_with_hard_keyboard 1")
            shell("am start -n io.github.paxtonpkj.trime.tv.probe/.MainActivity")
            val sessionsField = RimeDaemon::class.java.getDeclaredField("pendingTvSessions").apply { isAccessible = true }
            var actualImeSession = false
            val sessionDeadline = SystemClock.uptimeMillis() + 20000
            while (!actualImeSession && SystemClock.uptimeMillis() < sessionDeadline) {
                instrumentation.runOnMainSync { actualImeSession = (sessionsField.get(RimeDaemon) as Map<*, *>).containsKey(service.name) }
                if (!actualImeSession) SystemClock.sleep(100)
            }
            result.put("actualImeSessionCreatedBeforeTestSession", actualImeSession)
            assertTrue("The real InputMethodService must create the first session", actualImeSession)
            // Exercise the framework's actual first onCreateInputView, before opening any
            // product Activity. Merely observing a session misses theme access in that callback.
            val activeField = TrimeInputMethodService::class.java.getDeclaredField("activeTvService").apply { isAccessible = true }
            val viewField = TrimeInputMethodService::class.java.getDeclaredField("tvInputView").apply { isAccessible = true }
            var firstView: TvInputView? = null
            val viewDeadline = SystemClock.uptimeMillis() + 20000
            while (firstView == null && SystemClock.uptimeMillis() < viewDeadline) {
                instrumentation.runOnMainSync {
                    val active = (activeField.get(null) as java.lang.ref.WeakReference<*>).get() as? TrimeInputMethodService
                    val view = active?.let { viewField.get(it) as? TvInputView }
                    if (view?.isShown == true && view.isAttachedToWindow && active.isInputViewShown) firstView = view
                }
                if (firstView == null) SystemClock.sleep(100)
            }
            result.put("firstImeViewShownBeforeActivity", firstView != null).put("firstImeViewState", setup.state.value.toString())
            if (firstView == null) instrumentation.runOnMainSync {
                val active = (activeField.get(null) as java.lang.ref.WeakReference<*>).get() as? TrimeInputMethodService
                val view = active?.let { viewField.get(it) as? TvInputView }
                result.put("firstViewDiagnostics", JSONObject().put("service", active != null).put("view", view != null)
                    .put("attached", view?.isAttachedToWindow).put("viewShown", view?.isShown).put("inputViewShown", active?.isInputViewShown)
                    .put("windowVisible", view?.windowVisibility))
            }
            assertNotNull("Framework must show the real TV input view on the first session", firstView)
            val viewWhileWorking = setup.state.value is TvRimeSetupState.Working
            result.put("firstImeViewWhileWorking", viewWhileWorking)
            instrumentation.runOnMainSync {
                val active = (activeField.get(null) as java.lang.ref.WeakReference<*>).get() as TrimeInputMethodService
                listOf("inputView", "candidatesView").forEach { name ->
                    assertNull("TV must never construct the touch $name", TrimeInputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(active))
                }
                active.onInitializeInterface()
                active.onComputeInsets(android.inputmethodservice.InputMethodService.Insets())
                active.onStartInput(android.view.inputmethod.EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }, false)
                if (viewWhileWorking && setup.state.value is TvRimeSetupState.Working) assertFalse(active.tvRimeReady)
                fun descendants(view: android.view.View): List<android.view.View> = listOf(view) +
                    if (view is android.view.ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
                val controls = descendants(firstView!!)
                if (setup.state.value is TvRimeSetupState.Working) {
                    assertTrue(controls.single { it.contentDescription == "tv:n" }.performClick())
                    assertTrue(controls.single { it.contentDescription == "tv:phone" }.performClick())
                    assertNull(firstView!!.candidateController.state.value.line)
                    assertNull(active.phoneInputState)
                    result.put("preReadyLetterCandidatePhoneGated", true)
                } else result.put("preReadyLetterCandidatePhoneGated", "not observable: Ready before check")
            }
            val session = RimeDaemon.createSession("m4-fresh-first-ime-session", SetupReason.ImeSession)
            created = true
            var ran = false
            var rejected = false
            val sessionWhileWorking = setup.state.value is TvRimeSetupState.Working
            try { session.run { ran = true } } catch (_: TvSessionUnavailable) { rejected = true }
            result.put("preReadyOperationRejected", rejected).put("preReadyOperationExecuted", ran).put("sessionCheckWhileWorking", sessionWhileWorking)
            if (sessionWhileWorking && !ran) assertTrue("First session must gate native input before Ready", rejected)
            // Opening an Activity competes with preparation; timed runs open it after Ready.
            fun openSettings(): Boolean {
                settings = instrumentation.startActivitySync(Intent(context, TvSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as TvSettingsActivity
                var settingsReachable = false
                val settingsDeadline = SystemClock.uptimeMillis() + 15000
                while (!settingsReachable && SystemClock.uptimeMillis() < settingsDeadline) {
                    instrumentation.runOnMainSync {
                        settingsReachable = settings!!.hasWindowFocus() && settings!!.findViewById<android.view.View>(TvPageActivity.RECOVERY)?.isShown == true &&
                            settings!!.findViewById<android.view.View>(TvPageActivity.DIAGNOSTICS)?.isShown == true
                    }
                    if (!settingsReachable) SystemClock.sleep(100)
                }
                result.put("settingsRecoveryDiagnosticsReachable", settingsReachable)
                    .put("settingsObservedState", setup.state.value.toString())
                instrumentation.runOnMainSync {
                    result.put("settingsWindowFacts", JSONObject()
                        .put("hasWindowFocus", settings!!.hasWindowFocus())
                        .put("isFinishing", settings!!.isFinishing)
                        .put("isDestroyed", settings!!.isDestroyed)
                        .put("lifecycle", settings!!.lifecycle.currentState.name)
                        .put("decorShown", settings!!.window.decorView.isShown)
                        .put("recoveryShown", settings!!.findViewById<android.view.View>(TvPageActivity.RECOVERY)?.isShown)
                        .put("diagnosticsShown", settings!!.findViewById<android.view.View>(TvPageActivity.DIAGNOSTICS)?.isShown))
                }
                return settingsReachable
            }
            if (viewOnly) {
                assertTrue(openSettings())
                result.put("result", "pass")
                return@runBlocking
            }
            val ready = withTimeout(600000) { setup.state.first { it !is TvRimeSetupState.Working } }
            result.put("readyObservedNs", SystemClock.elapsedRealtimeNanos()).put("terminalState", ready.toString())
            // Observe late maintenance notifications without changing production waits.
            if (ready !is TvRimeSetupState.Ready) {
                result.put("postFailureObservationMs", 120000)
                delay(120000)
                result.put("postFailureState", setup.state.value.toString())
                result.put("postFailureSchemaSelection", withTimeoutOrNull(10000) { engine.selectSchema("tv_pinyin") })
            }
            assertTrue("Actual setup must reach Ready: $ready", ready is TvRimeSetupState.Ready)
            // Requirement: first cold-start preparation completes within 2 s, with no on-device compile.
            val firstReadyNs = synchronized(events) { events.first { it.getString("kind") == "setup" && it.getString("state").startsWith("Ready") }.getLong("atNs") }
            val preparationMs = (firstReadyNs - result.getLong("firstSessionRequestNs")) / 1e6
            val processStartMs = if (android.os.Build.VERSION.SDK_INT >= 24) android.os.Process.getStartElapsedRealtime() else -1L
            val deployMessages = synchronized(events) { events.count { it.getString("kind") == "deployMessage" } }
            val compiled = listOf(DataManager.stagingDir, File(DataManager.sharedDataDir, "build")).flatMap { dir ->
                dir.listFiles()?.filter { it.name.endsWith(".bin") }?.map { it.path }.orEmpty() }
            val backend = TvRimeSetupCoordinator::class.java.getDeclaredField("backend").apply { isAccessible = true }.get(setup)
            val steps = backend.javaClass.getDeclaredField("stepMillis").apply { isAccessible = true }.get(backend) as Map<*, *>
            result.put("stepMillis", JSONObject(synchronized(steps) { steps.entries.associate { it.key.toString() to it.value } }))
            result.put("preparationMs", preparationMs).put("processStartToReadyMs", if (processStartMs < 0) JSONObject.NULL else firstReadyNs / 1e6 - processStartMs)
                .put("deployMessages", deployMessages).put("onDeviceCompiledFiles", JSONArray(compiled))
                .put("prebuiltLinked", DataManager.tvPrebuilt?.isLinked() == true)
            assertEquals("No deployment may run on the TV", 0, deployMessages)
            assertTrue("No dictionary may be compiled on the TV: $compiled", compiled.isEmpty())
            assertTrue(DataManager.tvPrebuilt?.isLinked() == true)
            instrumentation.runOnMainSync {
                val active = (activeField.get(null) as java.lang.ref.WeakReference<*>).get() as TrimeInputMethodService
                assertSame("Ready must retain the TV view created before assets", firstView, viewField.get(active))
            }
            // The build-time table answers a real query; clear so nothing is learned.
            // The IME shares the one native session and applies its own editor options on
            // Ready; that job can interleave with these calls, so retry and record attempts.
            val attempts = JSONArray()
            var nihao = emptyList<String>()
            for (attempt in 1..5) {
                val probe = JSONObject().put("attempt", attempt)
                nihao = session.runOnReady {
                    assertEquals("tv_pinyin", selectedSchemaId())
                    probe.put("asciiBefore", getRuntimeOption("ascii_mode"))
                    setRuntimeOption("ascii_mode", false)
                    clearComposition()
                    probe.put("simulated", simulateKeySequence("nihao")).put("rawInput", getRawInput())
                    getCandidates(0, 5).map { it.text }.also { clearComposition() }
                }
                attempts.put(probe.put("candidates", JSONArray(nihao)))
                if (nihao.isNotEmpty()) break
                delay(500)
            }
            // Time until the first real query is answered: includes session establishment.
            result.put("nihaoProbe", attempts).put("nihaoFirstCandidates", JSONArray(nihao))
                .put("firstQueryMs", (SystemClock.elapsedRealtimeNanos() - result.getLong("firstSessionRequestNs")) / 1e6)
            assertEquals("你好", nihao.firstOrNull())
            assertEquals("APP_STORAGE", prefs.getString(AppPrefs.Profile.DATA_STORAGE_MODE, null))
            assertTrue(setupPrefs.getBoolean("storage_decided", false))
            result.put("afterStorageMode", prefs.getString(AppPrefs.Profile.DATA_STORAGE_MODE, null))
                .put("afterPersistedUriPermissions", context.contentResolver.persistedUriPermissions.size)
                .put("afterExternalUriConfigured", AppPrefs.defaultInstance().profile.externalRimeTreeUri.getValue().isNotEmpty())
                .put("runtimeReady", RimeDaemon.isRuntimeReady).put("result", "pass")
            assertTrue("Settings/recovery/diagnostics must be reachable", openSettings())
            assertTrue("Preparation took ${result.getDouble("preparationMs")} ms, limit 2000 ms", result.getDouble("preparationMs") <= 2000.0)
            SystemClock.sleep(2000)
        } catch (error: Throwable) {
            result.put("result", "fail").put("failure", error.toString())
            throw error
        } finally {
            sampling.set(false); sampler.join(2000)
            instrumentation.runOnMainSync { settings?.finish() }
            observers.cancel()
            if (created) RimeDaemon.destroySession("m4-fresh-first-ime-session")
            result.put("events", JSONArray(events.toList())).put("mainLatencySamples", JSONArray(latencies.toList()))
                .put("samplerRequestedIntervalMs", 100)
            File(output, if (steady) "lifecycle-steady.json" else "lifecycle.json").writeText(result.toString(2))
        }
    }
}
