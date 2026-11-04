// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.base

import android.content.res.AssetManager
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.Properties
import com.osfans.trime.ime.tv.setup.TvRimeFileOps
import com.osfans.trime.ime.tv.setup.TvRimeMigration
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {
    const val DEFAULT_CUSTOM_FILE_NAME = "default.custom.yaml"
    const val USER_CONFIG_FILE_NAME = "user.yaml"
    const val INSTALLATION_FILE_NAME = "installation.yaml"

    val POST_SCHEMA_DEPLOY_EXPORT_FILES =
        listOf(
            DEFAULT_CUSTOM_FILE_NAME,
            USER_CONFIG_FILE_NAME,
        )

    private const val DATA_CHECKSUMS_NAME = "checksums.json"

    private const val SCHEMA_LIST_CUSTOM_PATCH = """
      patch:
        schema_list:
          - schema: tv_pinyin
    """

    private val lock = ReentrantLock()
    private val fileOps = TvRimeFileOps()

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    // If Android version supports direct boot, we put the hierarchy in device encrypted storage
    // instead of credential encrypted storage so that data can be accessed before user unlock
    private val dataDir: File =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Timber.d("Using device protected storage")
            appContext.createDeviceProtectedStorageContext().dataDir
        } else {
            File(appContext.applicationInfo.dataDir)
        }

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    val sharedDataDir = File(appContext.getExternalFilesDir(null), "shared").also { it.mkdirs() }

    private val runtimeUserDataDir =
        File(appContext.getExternalFilesDir(null), "rime").also { it.mkdirs() }

    /** App-scoped path used by Rime at runtime. */
    val userDataDir get() = runtimeUserDataDir

    val prebuiltDataDir = File(sharedDataDir, "build")
    val stagingDir get() = File(userDataDir, "build")

    /**
     * Return the absolute path of the compiled config file
     * based on given resource id.
     *
     * @param resourceId usually equals the config file name without the extension
     * @return the absolute path of the compiled config file
     */
    @JvmStatic
    fun resolveDeployedResourcePath(resourceId: String): String {
        val defaultPath = File(stagingDir, "$resourceId.yaml")
        if (!defaultPath.exists()) {
            val fallbackPath = File(prebuiltDataDir, "$resourceId.yaml")
            if (fallbackPath.exists()) return fallbackPath.absolutePath
        }
        return defaultPath.absolutePath
    }

    internal val maintenanceMetadataDir get() = dataDir

    /** Build-time TV dictionary artifacts, linked from the installed native library directory. */
    val tvPrebuilt: TvPrebuiltData? by lazy {
        runCatching {
            val manifest = Properties().apply { appContext.assets.open("tv_prebuilt.properties").use { load(it) } }
            TvPrebuiltData(manifest, File(appContext.applicationInfo.nativeLibraryDir), File(dataDir, "tv-prebuilt"), OsLinks)
        }.onFailure { Timber.w(it, "TV prebuilt manifest unavailable") }.getOrNull()
    }

    private object OsLinks : TvPrebuiltData.Links {
        override fun readlink(link: File): String? = try { Os.readlink(link.path) } catch (_: ErrnoException) { null }
        override fun symlink(target: String, link: File) = Os.symlink(target, link.path)
        override fun rename(source: File, target: File) = Os.rename(source.path, target.path)
    }

    /** Exact bytes of every packaged file copied by sync, including non-dictionary resources. */
    internal fun bundledManagedAssetBytes(): Long = appContext.assets.dataChecksums().files
        .filter { it.value.isNotBlank() }.keys.sumOf { path ->
            // AssetInputStream.available() is the remaining uncompressed length; no inflation.
            appContext.assets.open(path).use { it.available().toLong() }
        }

    /**
     * Caller owns RimeMaintenanceMutex; dispatch file IO off Main.
     *
     * [copyAssets] = false (TV) only removes stale managed files: the TV runtime loads
     * build-time artifacts and never reads shared assets, so copying them would only
     * lengthen cold start. A later non-TV sync repairs every missing file by SHA.
     */
    internal fun syncInMaintenance(copyAssets: Boolean = true) = lock.withLock {
        val oldChecksumsFile = File(dataDir, DATA_CHECKSUMS_NAME)
        val checksumsBytes = appContext.assets.open(DATA_CHECKSUMS_NAME).use { it.readBytes() }
        val indexUnchanged = oldChecksumsFile.isFile && oldChecksumsFile.readBytes().contentEquals(checksumsBytes)
        if (!copyAssets && (indexUnchanged || !oldChecksumsFile.isFile)) {
            // TV fast path: nothing to copy, and with no differing old index nothing to delete.
            if (!indexUnchanged) copyManagedAsset(DATA_CHECKSUMS_NAME, dataDir.resolve(DATA_CHECKSUMS_NAME), durable = false)
            ensureDefaultCustom()
            return@withLock
        }
        val oldChecksums =
            oldChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val newChecksums = appContext.assets.dataChecksums()

        val changes = DataDiff.diff(oldChecksums, newChecksums)
        changes.sortedByDescending { it.ordinal }.forEach {
            Timber.d("Diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> if (copyAssets) {
                    val destPath = sharedDataDir.resolveSibling(it.path).absolutePath
                    copyManagedAsset(it.path, File(destPath), newChecksums.files.getValue(it.path))
                }
                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> FileUtils.delete(sharedDataDir.resolve(it.path.removePrefix("shared/"))).getOrThrow()
            }
        }

        // Stored checksums describe the last package, not the current bytes on disk. Repair
        // missing/corrupt managed files even when that package manifest has not changed.
        val copied = changes.filter { it is DataDiff.CreateFile || it is DataDiff.UpdateFile }.map { it.path }.toSet()
        if (copyAssets) newChecksums.files.filter { it.value.isNotBlank() && it.key !in copied }.forEach { (path, sha) ->
            val target = sharedDataDir.resolveSibling(path)
            if (!target.isFile || TvRimeMigration.sha256(target) != sha) copyManagedAsset(path, target, sha)
        }

        // Unchanged index: skip the durable rewrite (each fsync costs ~250 ms on the target TV).
        if (!indexUnchanged) {
            // TV copies nothing: a lost/torn index only means "nothing synced" next time.
            copyManagedAsset(DATA_CHECKSUMS_NAME, dataDir.resolve(DATA_CHECKSUMS_NAME), durable = copyAssets)
        }

        ensureDefaultCustom()

        Timber.d("Synced!")
    }

    private fun ensureDefaultCustom() {
        val custom = userDataDir.resolve(DEFAULT_CUSTOM_FILE_NAME)
        if (!custom.exists()) {
            if (custom.createNewFile()) {
                custom.writeText(SCHEMA_LIST_CUSTOM_PATCH.trimIndent())
            }
        }
    }

    private fun copyManagedAsset(path: String, target: File, expectedSha: String? = null, durable: Boolean = true) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tv-tmp")
        appContext.assets.open(path).use { input -> java.io.FileOutputStream(temp).use { input.copyTo(it); if (durable) it.fd.sync() } }
        if (expectedSha != null) check(TvRimeMigration.sha256(temp) == expectedSha) { "Asset checksum mismatch: $path" }
        fileOps.atomicReplace(temp, target)
    }
}
