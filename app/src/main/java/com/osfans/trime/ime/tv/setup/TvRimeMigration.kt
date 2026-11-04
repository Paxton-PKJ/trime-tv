package com.osfans.trime.ime.tv.setup

import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID

/** File-only transaction. Production callers dispatch to IO before entering these methods. */
class TvRimeMigration(
    private val directory: File,
    private val roots: Map<String, File>,
    private val appVersion: String,
    private val dictionaryVersion: String,
    private val stagingBytes: Long,
    private val availableBytes: () -> Long = { directory.parentFile.usableSpace },
    private val checkpoint: (Phase) -> Unit = {},
    private val managedAssetsBytes: Long = 0,
    private val fileOps: TvRimeFileOps = TvRimeFileOps(),
) {
    enum class Phase { Prepared, BackedUp, AssetsSynced, Deployed, Verified, Complete }
    data class Entry(val root: String, val path: String, val sha256: String, val bytes: Long)
    data class Manifest(val id: String, val appVersion: String, val dictionaryVersion: String,
        val phase: Phase, val entries: List<Entry>, val oldSchema: String)

    private val activeFile get() = File(directory, "active")
    private val restoredFile get() = File(directory, "restored")
    val activeId: String? get() = activeFile.takeIf { it.isFile }?.readText()?.trim()?.also { validId(it) }
    val restoredId: String? get() = restoredFile.takeIf { it.isFile }?.readLines()?.firstOrNull()?.also { validId(it) }
    val restoredVerifiedSchema: String? get() = restoredFile.takeIf { it.isFile }?.readLines()?.let {
        if (it.size == 3 && it[2] == "verified") it[1] else null
    }

    fun markRestoredVerified(id: String, schema: String) {
        if (restoredId != id || load(id).oldSchema != schema) throw SetupException("BACKUP_VERIFICATION_FAILED")
        atomicWrite(restoredFile, "$id\n$schema\nverified".toByteArray())
    }

    fun beginExplicitRetry() {
        val id = restoredId ?: return
        if (restoredVerifiedSchema == null && !retryGateActive) throw SetupException("RESTORE_INTERRUPTED")
        atomicWrite(restoredFile, "$id\n${load(id).oldSchema}\nretrying".toByteArray())
    }
    val retryGateActive: Boolean get() = restoredFile.takeIf { it.isFile }?.readLines()?.getOrNull(2) == "retrying"
    val currentPhase: Phase? get() = activeId?.let { load(it).phase }
    val pendingPhase: Phase? get() = currentPhase?.takeUnless { it == Phase.Complete }

    fun clearRestored() { fileOps.deleteIfExists(restoredFile) }
    fun isComplete(): Boolean = activeId?.let { load(it).let { m -> m.phase == Phase.Complete && m.dictionaryVersion == dictionaryVersion } } == true

    fun begin(oldSchema: String): String? {
        val previous = activeId?.let { load(it) }
        if (previous?.phase == Phase.Complete && previous.dictionaryVersion == dictionaryVersion) {
            val custom = File(roots.getValue("user"), "default.custom.yaml")
            val source = if (custom.isFile) custom.readText() else ""
            val original = previous.entries.find { it.root == "user" && it.path == "default.custom.yaml" }
            // A later external import may bring a NEW custom patch. Snapshot that original too;
            // an identical repeated import can reuse its already verified immutable original.
            // A missing patch holds nothing to protect; it is (re)created without a backup.
            // Compare without trailing whitespace: DataManager writes the same patch unterminated.
            if (!custom.isFile || source.trimEnd() == patchSchemaList(source).trimEnd() || original?.sha256 == sha256(custom)) {
                // Steady cold start: the backup is re-verified by restore() before any use,
                // so hashing every backup copy on each start only costs time.
                patchDefault()
                return null
            }
        }
        if (previous != null && previous.phase != Phase.Complete) {
            backup(previous)
            patchDefault()
            return previous.id
        }
        val entries = roots.flatMap { (name, root) ->
            val files = if (name == "metadata") sequenceOf(File(root, "checksums.json")) else root.walkTopDown()
            files.filter { it.isFile }.map { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                contained(name, path)
                Entry(name, path, sha256(file), file.length())
            }.toList()
        }
        val originals = entries.fold(0L) { sum, e -> Math.addExact(sum, e.bytes) }
        // Free space excludes existing runtime bytes. Reserve durable backup + its temporary
        // copy, ALL new managed bytes + temporary staging, and a separate compilation budget.
        val runtimeRequired = Math.addExact(Math.multiplyExact(managedAssetsBytes, 2), stagingBytes)
        val required = Math.addExact(Math.multiplyExact(originals, 2), runtimeRequired)
        if (availableBytes() < required || roots.filterKeys { it != "metadata" }.values.any { it.usableSpace < runtimeRequired }) throw SetupException("INSUFFICIENT_SPACE")
        directory.mkdirs()
        val id = UUID.randomUUID().toString()
        File(directory, id).mkdirs()
        if (entries.isEmpty()) {
            // Fresh install: nothing to back up or restore, and the runtime is never compiled
            // on the TV. One durable manifest replaces six per-phase fsyncs (~250 ms each on
            // the target TV); every start still links, selects and verifies before Ready.
            // The prebuilt TV runtime never reads default.custom.yaml; DataManager creates it.
            save(Manifest(id, appVersion, dictionaryVersion, Phase.Complete, entries, oldSchema))
            atomicWrite(activeFile, id.toByteArray())
            return id
        }
        val manifest = Manifest(id, appVersion, dictionaryVersion, Phase.Prepared, entries, oldSchema)
        save(manifest)
        atomicWrite(activeFile, id.toByteArray())
        checkpoint(Phase.Prepared)
        backup(manifest)
        patchDefault()
        return id
    }

    private fun backup(manifest: Manifest) {
        if (manifest.phase.ordinal >= Phase.BackedUp.ordinal) { verifyCopies(manifest); return }
        for (entry in manifest.entries) {
            val copy = copyPath(manifest.id, entry)
            if (!copy.isFile || sha256(copy) != entry.sha256) {
                val source = contained(entry.root, entry.path)
                if (!source.isFile || sha256(source) != entry.sha256) throw SetupException("BACKUP_SOURCE_CHANGED")
                atomicCopy(source, copy, entry.sha256)
            }
        }
        verifyCopies(manifest)
        advance(Phase.BackedUp)
    }

    fun advance(phase: Phase) {
        val id = activeId ?: return
        val manifest = load(id)
        if (manifest.phase.ordinal >= phase.ordinal) return
        check(phase.ordinal == manifest.phase.ordinal + 1) { "Non-sequential migration stage" }
        save(manifest.copy(phase = phase))
        checkpoint(phase)
    }

    fun complete() { advance(Phase.Verified); advance(Phase.Complete) }

    fun restore(id: String): Manifest {
        val manifest = load(id)
        if (manifest.phase.ordinal < Phase.BackedUp.ordinal) throw SetupException("BACKUP_INCOMPLETE")
        verifyCopies(manifest)
        val expected = manifest.entries.map { it.root to it.path }.toSet()
        val extras = runtimeFiles().filter { (root, path) -> (root to path) !in expected }
        // A killed restore must remain gated even if it dies during deletion/copy, before JNI.
        atomicWrite(restoredFile, id.toByteArray())
        extras.forEach { (root, path) -> fileOps.delete(contained(root, path)) }
        manifest.entries.forEach { entry -> atomicCopy(copyPath(id, entry), contained(entry.root, entry.path), entry.sha256) }
        if (!verifyRestoredFiles(id)) throw SetupException("BACKUP_VERIFICATION_FAILED")
        return manifest
    }

    fun verifyRestoredFiles(id: String): Boolean {
        val manifest = load(id)
        verifyCopies(manifest)
        return runtimeFiles().toSet() == manifest.entries.map { it.root to it.path }.toSet() &&
            manifest.entries.all { entry -> contained(entry.root, entry.path).let { it.isFile && sha256(it) == entry.sha256 } }
    }

    private fun runtimeFiles(): List<Pair<String, String>> = roots.flatMap { (name, root) ->
        val files = if (name == "metadata") sequenceOf(File(root, "checksums.json")) else root.walkTopDown()
        files.filter { it.isFile }.map { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            contained(name, path)
            name to path
        }.toList()
    }

    fun verifySnapshot(id: String): Manifest = load(id).also { verifyCopies(it) }

    fun load(id: String): Manifest {
        validId(id)
        val raw = File(directory, "$id/manifest").readText()
        val body = raw.substringAfter('\n', "")
        if (raw.substringBefore('\n') != sha256(body.toByteArray())) throw SetupException("MANIFEST_INVALID", false)
        val p = Properties().apply { load(StringReader(body)) }
        if (p.getProperty("id") != id) throw SetupException("MANIFEST_INVALID", false)
        val count = p.getProperty("count").toInt()
        require(count in 0..100000)
        val entries = (0 until count).map { index ->
            Entry(p.getProperty("$index.root"), p.getProperty("$index.path"), p.getProperty("$index.sha256"), p.getProperty("$index.bytes").toLong())
                .also { contained(it.root, it.path); copyPath(id, it); require(it.sha256.matches(Regex("[a-f0-9]{64}"))) }
        }
        require(entries.map { it.root to it.path }.distinct().size == entries.size)
        return Manifest(id, p.getProperty("appVersion"), p.getProperty("dictionaryVersion"), Phase.valueOf(p.getProperty("phase")), entries, p.getProperty("oldSchema"))
    }

    private fun save(manifest: Manifest) {
        val p = Properties().apply {
            setProperty("id", manifest.id); setProperty("appVersion", manifest.appVersion)
            setProperty("dictionaryVersion", manifest.dictionaryVersion); setProperty("phase", manifest.phase.name)
            setProperty("oldSchema", manifest.oldSchema); setProperty("count", manifest.entries.size.toString())
            manifest.entries.forEachIndexed { i, e ->
                setProperty("$i.root", e.root); setProperty("$i.path", e.path)
                setProperty("$i.sha256", e.sha256); setProperty("$i.bytes", e.bytes.toString())
            }
        }
        val body = StringWriter().also { p.store(it, null) }.toString()
        atomicWrite(File(directory, "${manifest.id}/manifest"), (sha256(body.toByteArray()) + "\n" + body).toByteArray())
    }

    private fun verifyCopies(manifest: Manifest) {
        manifest.entries.forEach { entry ->
            val copy = copyPath(manifest.id, entry)
            if (!copy.isFile || copy.length() != entry.bytes || sha256(copy) != entry.sha256) throw SetupException("BACKUP_CHECKSUM_FAILED", false)
        }
    }
    private fun validId(id: String) { require(id.matches(Regex("[a-zA-Z0-9-]{1,80}"))) { "Unsafe backup id" } }
    private fun contained(root: String, path: String): File {
        if (root !in setOf("shared", "user", "metadata") || root == "metadata" && path != "checksums.json") throw SetupException("BACKUP_PATH_REJECTED", false)
        val base = roots[root] ?: throw SetupException("BACKUP_PATH_REJECTED", false)
        if (path.isEmpty() || path.startsWith('/') || path.contains('\\') || path.split('/').any { it == ".." || it == "." || it.contains(':') }) throw SetupException("BACKUP_PATH_REJECTED", false)
        val file = File(base, path).canonicalFile
        if (!fileOps.isContained(base, file)) throw SetupException("BACKUP_PATH_REJECTED", false)
        return file
    }
    private fun copyPath(id: String, entry: Entry): File {
        validId(id); contained(entry.root, entry.path)
        val base = File(directory, "$id/files").canonicalFile
        if (!fileOps.isContained(directory, base)) throw SetupException("BACKUP_PATH_REJECTED", false)
        val copy = File(base, "${entry.root}/${entry.path}").canonicalFile
        if (!fileOps.isContained(base, copy)) throw SetupException("BACKUP_PATH_REJECTED", false)
        return copy
    }

    private fun patchDefault() {
        val file = File(roots.getValue("user"), "default.custom.yaml")
        val source = if (file.isFile) file.readText() else ""
        val patched = patchSchemaList(source)
        if (!file.isFile || source != patched) atomicWrite(file, patched.toByteArray())
    }

    private fun atomicCopy(source: File, target: File, expected: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tv-tmp")
        source.inputStream().use { input -> java.io.FileOutputStream(temp).use { input.copyTo(it); it.fd.sync() } }
        if (sha256(temp) != expected) throw SetupException("BACKUP_CHECKSUM_FAILED", false)
        fileOps.atomicReplace(temp, target)
    }
    private fun atomicWrite(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tv-tmp")
        java.io.FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
        fileOps.atomicReplace(temp, target)
    }

    companion object {
        fun sha256(file: File): String = file.inputStream().use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            while (true) { val count = stream.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun patchSchemaList(source: String): String {
            val newline = if (source.contains("\r\n")) "\r\n" else "\n"
            val lines = source.split(Regex("\r?\n")).toMutableList()
            val patchIndex = lines.indexOfFirst { it.matches(Regex("patch:\\s*(#.*)?")) }
            if (patchIndex < 0) {
                if (lines.any { it.trimStart().matches(Regex("[\"']?patch[\"']?:.*")) }) throw SetupException("CUSTOM_PATCH_UNSUPPORTED")
                return source.trimEnd() + (if (source.isBlank()) "" else newline) + "patch:" + newline + "  schema_list:" + newline + "    - schema: tv_pinyin" + newline
            }
            val patchEnd = ((patchIndex + 1) until lines.size).firstOrNull { lines[it].isNotBlank() && !lines[it].startsWith(' ') && !lines[it].startsWith('#') } ?: lines.size
            val firstChild = ((patchIndex + 1) until patchEnd).firstOrNull { lines[it].isNotBlank() && !lines[it].trimStart().startsWith('#') }
            if (firstChild != null && lines[firstChild].takeWhile { it == ' ' }.length != 2) throw SetupException("CUSTOM_PATCH_UNSUPPORTED")
            val schema = ((patchIndex + 1) until patchEnd).firstOrNull { lines[it].matches(Regex("  [\"']?schema_list[\"']?:.*")) }
            if (schema != null) {
                var end = schema + 1
                while (end < patchEnd && (lines[end].isBlank() || lines[end].startsWith("    "))) end++
                lines.subList(schema, end).clear()
                lines.addAll(schema, listOf("  schema_list:", "    - schema: tv_pinyin"))
            } else lines.addAll(patchIndex + 1, listOf("  schema_list:", "    - schema: tv_pinyin"))
            return lines.joinToString(newline).trimEnd() + newline
        }
    }
}
