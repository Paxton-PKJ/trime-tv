// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.system.Os
import androidx.preference.PreferenceManager
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.Rime
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.tv.setup.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.Properties

/** Isolated-package only. Configuration is supplied by the host while this process is stopped. */
class TvMigrationDeviceTest {
    @Test fun testConfiguredMigrationCase() = runBlocking {
        val instrumentation = TvSetupTestRunner.current
        instrumentation.waitForIdleSync()
        val context = instrumentation.targetContext
        require(context.packageName == PACKAGE)
        assertEquals("APP_STORAGE", PreferenceManager.getDefaultSharedPreferences(context).getString(AppPrefs.Profile.DATA_STORAGE_MODE, null))
        assertTrue(context.contentResolver.persistedUriPermissions.isEmpty())
        assertTrue(AppPrefs.defaultInstance().profile.externalRimeTreeUri.getValue().isEmpty())
        val control = File(context.filesDir, "m4-device-control")
        val config = Properties().apply { File(control, "case.properties").inputStream().use { load(it) } }
        val caseId = config.getProperty("caseId").also { require(it.matches(Regex("[a-zA-Z0-9-]{1,80}"))) }
        val action = config.getProperty("action", "upgrade")
        require(action in setOf("upgrade", "resume", "space", "restore", "gate", "retry"))
        val fault = config.getProperty("fault", "none").also { require(it in setOf("none", "exception", "kill")) }
        val phase = config.getProperty("phase")?.let { TvRimeMigration.Phase.valueOf(it) }
        val restoreBoundary = config.getProperty("restoreBoundary", "none")
        require(restoreBoundary in setOf("none", "copy", "preNative"))
        val output = File(context.getExternalFilesDir(null), "m4-migration/$caseId").apply { mkdirs() }
        fun event(kind: String, fields: JSONObject = JSONObject()) {
            fields.put("kind", kind).put("atNs", SystemClock.elapsedRealtimeNanos()).put("pid", Process.myPid())
            FileOutputStream(File(output, "events.jsonl"), true).use { it.write((fields.toString() + "\n").toByteArray()); it.fd.sync() }
        }
        fun fire(point: String) {
            if (fault == "none") return
            val fired = File(control, "$caseId-fired")
            if (!fired.createNewFile()) return
            FileOutputStream(fired).use { it.write(point.toByteArray()); it.fd.sync() }
            event("injected", JSONObject().put("point", point).put("fault", fault))
            if (fault == "kill") { Process.killProcess(Process.myPid()); error("killProcess returned") }
            throw SetupException("TEST_ONE_SHOT_$point")
        }
        val setup = RimeDaemon.tvSetup as TvRimeSetupCoordinator
        val engine = field(RimeDaemon, "realRime\$delegate").get(RimeDaemon).let { (it as Lazy<*>).value as Rime }
        // Reflection is confined to this instrumentation process and fails closed on drift.
        assertFalse("Cold instrumentation must precede native startup", engine.isReady)
        for (name in listOf("sessions", "pendingTvSessions")) assertTrue((field(RimeDaemon, name).get(RimeDaemon) as Map<*, *>).isEmpty())
        val backendField = field(setup, "backend")
        val backend = backendField.get(setup) as TvRimeSetupBackend
        assertEquals("com.osfans.trime.ime.tv.setup.AndroidTvRimeSetupBackend", backend.javaClass.name)
        val delegateField = field(backend, "migration\$delegate")
        assertFalse("Do not replace an already used migration", (delegateField.get(backend) as Lazy<*>).isInitialized())
        val directory = File(context.filesDir, "tv-migrations")
        val roots = mapOf("shared" to DataManager.sharedDataDir, "user" to DataManager.userDataDir, "metadata" to DataManager.maintenanceMetadataDir)
        for ((_, root) in roots) assertTrue("Every root must belong to the isolated package", root.canonicalPath.contains("/$PACKAGE/") || root.canonicalPath.endsWith("/$PACKAGE"))
        lateinit var migration: TvRimeMigration
        var restoreCopySeen = false
        val ops = TvRimeFileOps { source, target ->
            Os.rename(source.absolutePath, target.absolutePath)
            // Actual per-file atomic restore boundary, before native verification/startup.
            if (action == "restore" && restoreBoundary == "copy" && !restoreCopySeen &&
                File(directory, "restored").isFile && roots.values.any { target.canonicalPath.startsWith(it.canonicalPath + "/") }) {
                restoreCopySeen = true
                fire("RESTORE_COPY")
            }
        }
        val assetBytes = 0L // production TV backend: no managed asset writes, no compile budget
        migration = TvRimeMigration(directory, roots, BuildConfig.BUILD_VERSION_NAME,
            TvRimeSetupCoordinator.DICTIONARY_VERSION, stagingBytes = 0,
            availableBytes = { if (action == "space") 0L else directory.parentFile!!.usableSpace },
            checkpoint = { p -> event("checkpoint", JSONObject().put("phase", p.name).put("backupId", migration.activeId)); if (phase == p) fire(p.name) },
            fileOps = ops)
        field(backend, "fileOps").set(backend, ops)
        delegateField.set(backend, lazyOf(migration))
        assertSame(migration, (delegateField.get(backend) as Lazy<*>).value)
        val observed = object : TvRimeSetupBackend by backend {
            override suspend fun verifyRestoredBackup(backupId: String): String? {
                assertFalse("JNI must still be stopped at restored SHA proof", engine.isReady)
                assertTrue(migration.verifyRestoredFiles(backupId))
                val manifest = migration.verifySnapshot(backupId)
                manifest.entries.forEach { entry -> assertEquals(entry.bytes, File(roots.getValue(entry.root), entry.path).length()) }
                event("restoreExactBeforeNative", JSONObject().put("backupId", backupId).put("entries", manifest.entries.size)
                    .put("oldSchema", manifest.oldSchema).put("allLengthsAndShaVerified", true))
                if (restoreBoundary == "preNative") fire("RESTORE_PRE_NATIVE")
                return backend.verifyRestoredBackup(backupId)
            }
        }
        backendField.set(setup, observed)
        val before = fingerprints(roots)
        val beforeActive = migration.activeId
        event("begin", JSONObject().put("action", action).put("phase", phase?.name).put("fault", fault)
            .put("managedAssetsBytes", assetBytes).put("stagingBytes", 0)
            .put("persistedUriGrants", context.contentResolver.persistedUriPermissions.size))
        val observer = launch(Dispatchers.Unconfined) { setup.state.collect { event("setup", JSONObject().put("state", it.toString())) } }
        try {
            val state = withTimeout(660000) {
                when (action) {
                    "restore" -> setup.restoreBackup(config.getProperty("backupId") ?: requireNotNull(migration.activeId))
                    "gate" -> {
                        val first = setup.ensureReady(SetupRequest(SetupReason.Activity))
                        val second = setup.ensureReady(SetupRequest(SetupReason.ImeSession))
                        assertEquals(first, second)
                        assertEquals(beforeActive, migration.activeId)
                        assertEquals(before, fingerprints(roots))
                        first
                    }
                    else -> setup.ensureReady(SetupRequest(if (action == "retry") SetupReason.Retry else SetupReason.Activity))
                }
            }
            if (action == "space") {
                assertTrue(state is TvRimeSetupState.Failed)
                assertEquals("INSUFFICIENT_SPACE", (state as TvRimeSetupState.Failed).error.code)
                assertEquals(before, fingerprints(roots)); assertEquals(beforeActive, migration.activeId)
                assertFalse(directory.exists())
                event("zeroBudgetUnchanged", JSONObject().put("fileCount", before.size))
            } else if (action == "gate") {
                assertTrue(state is TvRimeSetupState.RestoredBackup || state is TvRimeSetupState.Failed)
                if (state is TvRimeSetupState.RestoredBackup) assertEquals("luna_pinyin", state.schemaId)
                else assertEquals("RESTORE_INTERRUPTED", (state as TvRimeSetupState.Failed).error.code)
            } else if (fault != "none" && File(control, "$caseId-fired").isFile) {
                assertTrue("Injected exception must gate Ready", state is TvRimeSetupState.Failed)
            } else if (action == "restore") {
                assertTrue("Product restore must return its independent state: $state", state is TvRimeSetupState.RestoredBackup)
                assertEquals("luna_pinyin", engine.selectedSchemaId())
                assertEquals("luna_pinyin", migration.restoredVerifiedSchema)
                assertFalse(File(directory, "runtime.properties").exists())
            } else {
                assertTrue("Real pipeline must reach Ready: $state", state is TvRimeSetupState.Ready)
                assertEquals("tv_pinyin", engine.selectedSchemaId())
                assertTrue(migration.isComplete())
                val id = requireNotNull(migration.activeId)
                assertEquals("luna_pinyin", migration.verifySnapshot(id).oldSchema)
                val originalCustom = File(directory, "$id/files/user/default.custom.yaml").readText()
                assertEquals("Every other custom key must survive", TvRimeMigration.patchSchemaList(originalCustom), File(roots.getValue("user"), "default.custom.yaml").readText())
            }
            event("terminal", JSONObject().put("state", state.toString()).put("result", "pass").put("backupId", migration.activeId)
                .put("runtimeReady", engine.isReady).put("phase", migration.currentPhase?.name))
        } finally {
            observer.cancel()
            // Do not restore test-injected delegates while maintenance might be running.
            // The host stops only this isolated process before its next case.
        }
    }

    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun fingerprints(roots: Map<String, File>): Map<String, String> = roots.flatMap { (name, root) ->
        val files = if (name == "metadata") sequenceOf(File(root, "checksums.json")) else root.walkTopDown()
        files.filter { it.isFile }.map { "$name/${it.relativeTo(root).invariantSeparatorsPath}" to TvRimeMigration.sha256(it) }.toList()
    }.toMap()
    companion object { private const val PACKAGE = "io.github.paxtonpkj.trime.tv.m4upgrade.debug" }
}
