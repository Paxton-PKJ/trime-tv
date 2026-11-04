package com.osfans.trime.ime.tv.setup

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.preference.PreferenceManager
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.Rime
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.sync.DataStorageMode
import com.osfans.trime.data.sync.RimeDataSync
import com.osfans.trime.util.appContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import timber.log.Timber
import java.util.Properties

/** Internal phases: caller already owns the process maintenance lock. Never acquire it here. */
interface TvRimeSetupBackend {
    suspend fun prepareStorage()
    suspend fun quiesceAndFlush()
    suspend fun backupAndMigrate(): String?
    suspend fun syncManagedAssets()
    suspend fun importExternalToLocalIfConfigured()
    suspend fun deployAndSelectTvSchema()
    suspend fun syncUserDataAndAwait(): Boolean
    suspend fun exportExternalIfConfigured(): Boolean
    suspend fun isTvRuntimeReady(dictionaryVersion: String): Boolean
    suspend fun verifyTvSchema(): Boolean
    suspend fun restore(backupId: String)
    suspend fun verifyRestoredBackup(backupId: String): String?

    // Persisted transaction hooks; defaults keep small fake backends independent of Android/files.
    suspend fun restoredBackup(): TvRimeSetupState.RestoredBackup? = null
    suspend fun clearRestoredBackup() {}
    suspend fun beginExplicitRetry() {}
    suspend fun pendingMigrationPhase(): TvRimeMigration.Phase? = null
    suspend fun markVerified() {}
    suspend fun currentBackupId(): String? = null
}

fun isTvDevice(context: Context = appContext): Boolean =
    context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

internal class AndroidTvRimeSetupBackend(private val rime: Rime) : TvRimeSetupBackend {
    private val fileOps = TvRimeFileOps()
    private val directory get() = File(appContext.filesDir, "tv-migrations")
    private val runtimeStamp get() = File(directory, "runtime.properties")
    private val roots get() = mapOf("shared" to DataManager.sharedDataDir, "user" to DataManager.userDataDir,
        "metadata" to DataManager.maintenanceMetadataDir)
    private var oldSchema = ".default"
    private var pendingStamp: Properties? = null
    // Phase read once per preparation: a completed migration needs no further manifest reads.
    private var migrationComplete = false
    // TV writes no managed assets and compiles nothing, so only backup copies need space.
    private val migration by lazy {
        TvRimeMigration(directory, roots, BuildConfig.BUILD_VERSION_NAME,
            TvRimeSetupCoordinator.DICTIONARY_VERSION, stagingBytes = 0, fileOps = fileOps)

    }

    /** Last per-step durations (ms); logcat is unavailable on some TVs, so keep them readable. */
    internal val stepMillis: MutableMap<String, Long> = java.util.Collections.synchronizedMap(LinkedHashMap())

    private suspend inline fun <T> timed(step: String, block: () -> T): T {
        val start = android.os.SystemClock.elapsedRealtime()
        return block().also {
            val elapsed = android.os.SystemClock.elapsedRealtime() - start
            stepMillis[step] = elapsed
            com.osfans.trime.ime.tv.TvStartupTrace.step(step, elapsed)
            Timber.i("TV setup %s took %d ms", step, elapsed)
        }
    }

    override suspend fun prepareStorage() = timed("prepareStorage") { withContext(Dispatchers.IO) {
        val prefs = AppPrefs.defaultInstance().profile
        val decision = appContext.getSharedPreferences("tv_rime_setup", Context.MODE_PRIVATE)
        if (!decision.getBoolean("storage_decided", false)) {
            val defaultPrefs = PreferenceManager.getDefaultSharedPreferences(appContext)
            val configured = defaultPrefs.contains(AppPrefs.Profile.DATA_STORAGE_MODE)
            val hasData = listOf(DataManager.userDataDir, DataManager.sharedDataDir).any { root -> root.walkTopDown().any { it.isFile } }
            val hasAuthorization = prefs.externalRimeTreeUri.getValue().isNotEmpty() || appContext.contentResolver.persistedUriPermissions.isNotEmpty()
            if (!configured && !hasData && !hasAuthorization) {
                check(defaultPrefs.edit().putString(AppPrefs.Profile.DATA_STORAGE_MODE, DataStorageMode.APP_STORAGE.name).commit())
            }
            // The durable mode above is what matters; if this flag is lost, re-deciding sees
            // the configured mode and changes nothing. Saves one fsync on the first start.
            decision.edit().putBoolean("storage_decided", true).apply()
        }
        if (!RimeDataSync.isRuntimeReady()) throw SetupException("LOCAL_STORAGE_UNAVAILABLE")
        if (RimeDataSync.usesExternalSync() && !RimeDataSync.hasExternalAccess()) throw SetupException("EXTERNAL_ACCESS_REQUIRED")
    } }

    override suspend fun quiesceAndFlush() = timed("quiesceAndFlush") {
        pendingStamp = null
        migrationComplete = false
        oldSchema = if (rime.isReady) rime.selectedSchemaId() else withContext(Dispatchers.IO) { configuredSchema() ?: ".default" }
        rime.quiesceInMaintenance()
    }

    private fun configuredSchema(): String? {
            val user = File(DataManager.userDataDir, "user.yaml")
            val custom = File(DataManager.userDataDir, "default.custom.yaml")
            val previous = user.takeIf { it.isFile }?.readText()?.let { Regex("previously_selected_schema:\\s*[\"']?([a-zA-Z0-9_]+)").find(it)?.groupValues?.get(1) }
            return previous ?: custom.takeIf { it.isFile }?.readText()?.let { Regex("schema:\\s*[\"']?([a-zA-Z0-9_]+)").find(it)?.groupValues?.get(1) }
    }

    override suspend fun importExternalToLocalIfConfigured() {
        if (!RimeDataSync.usesExternalSync()) return
        if (!RimeDataSync.hasExternalAccess()) throw SetupException("EXTERNAL_ACCESS_REQUIRED")
        val stats = RimeDataSync.importToLocal(showProgress = false).getOrElse { throw SetupException("EXTERNAL_IMPORT_FAILED", cause = it) }
        if (stats.failed != 0) throw SetupException("EXTERNAL_IMPORT_FAILED")
    }

    override suspend fun backupAndMigrate(): String? = timed("backupAndMigrate") { withContext(Dispatchers.IO) {
        // External import can bring a different previously selected schema than the local runtime.
        if (RimeDataSync.usesExternalSync()) oldSchema = configuredSchema() ?: oldSchema
        migration.begin(oldSchema)
    } }

    override suspend fun syncManagedAssets() = timed("syncManagedAssets") { withContext(Dispatchers.IO) {
        val phase = migration.pendingPhase
        migrationComplete = phase == null && migration.activeId != null
        if (phase == null || phase.ordinal < TvRimeMigration.Phase.AssetsSynced.ordinal) DataManager.syncInMaintenance(copyAssets = false)
        if (!migrationComplete) migration.advance(TvRimeMigration.Phase.AssetsSynced)
    } }

    override suspend fun deployAndSelectTvSchema() = timed("deployAndSelectTvSchema") {
        // Dictionaries were compiled on the build host; the TV only links and loads them.
        val prebuilt = DataManager.tvPrebuilt ?: throw SetupException("TV_PREBUILT_MISSING", canRetry = false)
        if (!timed("link") { withContext(Dispatchers.IO) { prebuilt.link() } }) throw SetupException("TV_PREBUILT_MISSING", canRetry = false)
        timed("nativeStart") { rime.startInMaintenance() }
        if (!timed("selectSchema") { rime.selectSchema(TvRimeSetupCoordinator.SCHEMA_ID) }) throw SetupException("TV_SCHEMA_SELECTION_FAILED")
        if (!migrationComplete) withContext(Dispatchers.IO) { migration.advance(TvRimeMigration.Phase.Deployed) }
    }

    override suspend fun syncUserDataAndAwait(): Boolean = rime.syncUserDataInMaintenance()
    override suspend fun exportExternalIfConfigured(): Boolean = RimeDataSync.exportToExternal().let { it.isSuccess && it.getOrNull()?.failed == 0 }

    override suspend fun verifyTvSchema(): Boolean = timed("verifyTvSchema") {
        if (!rime.isReady || rime.selectedSchemaId() != TvRimeSetupCoordinator.SCHEMA_ID) return@timed false
        withContext(Dispatchers.IO) {
            if (DataManager.tvPrebuilt?.isLinked() != true) return@withContext false
            pendingStamp = fingerprints()
            true
        }
    }

    /** Cheap per-start identity: no hashing of the dictionary; only the small asset index. */
    private fun fingerprints(): Properties = Properties().apply {
        val prebuilt = DataManager.tvPrebuilt ?: throw SetupException("TV_PREBUILT_MISSING", canRetry = false)
        setProperty("version", TvRimeSetupCoordinator.DICTIONARY_VERSION)
        prebuilt.stamp().forEach { (key, value) -> setProperty(key, value) }
        setProperty("checksums.sha", TvRimeMigration.sha256(File(DataManager.maintenanceMetadataDir, "checksums.json")))
    }

    override suspend fun isTvRuntimeReady(dictionaryVersion: String): Boolean = timed("isTvRuntimeReady") { runtimeReady(dictionaryVersion) }

    private suspend fun runtimeReady(dictionaryVersion: String): Boolean {
        if (RimeDataSync.usesExternalSync() && !RimeDataSync.hasExternalAccess()) return false
        if (!rime.isReady || rime.selectedSchemaId() != TvRimeSetupCoordinator.SCHEMA_ID) return false
        return withContext(Dispatchers.IO) {
            runCatching {
                val expected = pendingStamp ?: Properties().apply { runtimeStamp.inputStream().use { load(it) } }
                expected.getProperty("version") == dictionaryVersion && expected == fingerprints() && (pendingStamp != null || migration.isComplete())
            }.getOrDefault(false)
        }
    }

    override suspend fun markVerified() = timed("markVerified") { withContext(Dispatchers.IO) {
        val stamp = pendingStamp ?: error("Runtime not verified")
        val saved = timed("markVerified.read") { runCatching { Properties().apply { runtimeStamp.inputStream().use { load(it) } } }.getOrNull() }
        if (saved != stamp) timed("markVerified.write") {
            directory.mkdirs()
            val temp = File(directory, "runtime.tmp")
            // Only a fast-path hint: a lost or torn stamp just means verifying again.
            java.io.FileOutputStream(temp).use { stamp.store(it, null) }
            fileOps.atomicReplace(temp, runtimeStamp)
        }
        if (!migrationComplete) timed("markVerified.complete") { migration.complete() }
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            Timber.i("TV setup Ready %d ms after process start", android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())
        }
    } }

    override suspend fun currentBackupId(): String? = withContext(Dispatchers.IO) { migration.activeId }
    override suspend fun beginExplicitRetry() = withContext(Dispatchers.IO) { migration.beginExplicitRetry() }
    override suspend fun pendingMigrationPhase(): TvRimeMigration.Phase? = withContext(Dispatchers.IO) { migration.pendingPhase }
    override suspend fun clearRestoredBackup() = withContext(Dispatchers.IO) { migration.clearRestored() }

    override suspend fun restore(backupId: String) = withContext(Dispatchers.IO) {
        fileOps.deleteIfExists(runtimeStamp)
        migration.restore(backupId)
        Unit
    }

    override suspend fun verifyRestoredBackup(backupId: String): String? {
        val manifest = withContext(Dispatchers.IO) {
            if (!migration.verifyRestoredFiles(backupId)) throw SetupException("BACKUP_VERIFICATION_FAILED")
            migration.verifySnapshot(backupId)
        }
        // Every restored runtime SHA was checked before native startup can update database metadata.
        // Load the backup's own deployed artifacts; prebuilt-only startup never compiles them.
        if (!rime.isReady) rime.startInMaintenance(useTvPrebuilt = false)
        if (manifest.oldSchema == ".default" || !rime.selectSchema(manifest.oldSchema)) return null
        val actual = rime.selectedSchemaId().takeIf { it == manifest.oldSchema } ?: return null
        withContext(Dispatchers.IO) { migration.markRestoredVerified(backupId, actual) }
        return actual
    }

    override suspend fun restoredBackup(): TvRimeSetupState.RestoredBackup? = timed("restoredBackup") {
        withContext(Dispatchers.IO) {
            val id = migration.restoredId ?: return@withContext null
            val manifest = migration.verifySnapshot(id)
            if (migration.retryGateActive) throw SetupException("RESTORED_RETRY_FAILED")
            if (migration.restoredVerifiedSchema != manifest.oldSchema) throw SetupException("RESTORE_INTERRUPTED")
            // A later Activity/IME only displays the durable result; it does not restart/migrate
            // the engine or rewrite restored user databases. Explicit Retry leaves this gate.
            TvRimeSetupState.RestoredBackup(manifest.oldSchema, id)
        }
    }

}
