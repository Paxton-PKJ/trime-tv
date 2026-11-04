// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.data.base

import java.io.File
import java.io.IOException
import java.util.Properties

/**
 * Rime TV artifacts compiled on the build host (tools/tv-dict/generate_prebuilt.py).
 *
 * They ship as lib/<abi>/libtvrime_*.so, so the package installer extracts them into the
 * read-only native library directory. A cold start only (re)creates symlinks with the
 * names librime resolves; it never copies, hashes or compiles dictionary data.
 */
class TvPrebuiltData(
    private val manifest: Properties,
    private val libraryDir: File,
    val directory: File,
    private val links: Links,
) {
    data class Artifact(val name: String, val library: String, val bytes: Long)

    interface Links {
        fun readlink(link: File): String?
        fun symlink(target: String, link: File)
        fun rename(source: File, target: File)
    }

    val id: String = manifest.getProperty("id")?.takeIf { it.matches(Regex("[a-f0-9]{16}")) }
        ?: throw IOException("Invalid TV prebuilt manifest id")

    val artifacts: List<Artifact> = manifest.stringPropertyNames().filter { it != "id" && it != "librime" }.sorted().map { name ->
        require(name.matches(Regex("[a-z_]+(\\.[a-z_]+)?\\.(bin|yaml)"))) { "Unsafe artifact name: $name" }
        val (library, bytes) = manifest.getProperty(name).split(':').let { it[0] to it[1].toLong() }
        require(library.matches(Regex("libtvrime_[a-z]+\\.so"))) { "Unsafe artifact library: $library" }
        Artifact(name, library, bytes)
    }.also { if (it.none { a -> a.name.endsWith(".table.bin") }) throw IOException("TV prebuilt manifest has no table") }

    /** Ensures every artifact is linked to the installed copy; returns false if any is missing. */
    fun link(): Boolean {
        directory.mkdirs()
        for (artifact in artifacts) {
            val target = File(libraryDir, artifact.library)
            if (!target.isFile || target.length() != artifact.bytes) return false
            val link = File(directory, artifact.name)
            if (links.readlink(link) == target.path) continue
            // Same-directory rename replaces an old link (e.g. after an update moved
            // nativeLibraryDir) atomically; librime never sees a missing artifact.
            val temp = File(directory, artifact.name + ".tv-link")
            temp.delete()
            links.symlink(target.path, temp)
            links.rename(temp, link)
        }
        val expected = artifacts.map { it.name }.toSet()
        directory.listFiles()?.filter { it.name !in expected }?.forEach { it.delete() }
        return isLinked()
    }

    fun isLinked(): Boolean = artifacts.all { artifact ->
        val target = File(libraryDir, artifact.library)
        links.readlink(File(directory, artifact.name)) == target.path && target.isFile && target.length() == artifact.bytes
    }

    /** Cheap identity of the linked runtime: manifest id plus installed paths and sizes. */
    fun stamp(): Map<String, String> = mapOf("prebuilt.id" to id, "prebuilt.libraryDir" to libraryDir.path) +
        artifacts.associate { "prebuilt.${it.name}" to File(libraryDir, it.library).length().toString() }
}
