package com.osfans.trime.ime.tv.setup

import android.system.Os
import java.io.File
import java.io.IOException

/** API 21 file boundary. POSIX rename atomically replaces a same-directory destination. */
class TvRimeFileOps(
    private val rename: (File, File) -> Unit = { source, target -> Os.rename(source.absolutePath, target.absolutePath) },
) {
    fun atomicReplace(source: File, target: File) {
        val sourceParent = source.parentFile?.canonicalFile ?: throw IOException("Temporary file has no parent")
        val targetParent = target.parentFile?.canonicalFile ?: throw IOException("Destination has no parent")
        if (sourceParent != targetParent || !source.isFile || source.canonicalFile == target.canonicalFile) {
            throw IOException("Atomic replacement requires a distinct temporary file in the destination directory")
        }
        try {
            rename(source, target)
        } catch (e: Exception) {
            // Never delete the old destination or copy over it as a fallback: rename failure
            // must leave the old manifest/config intact and the transaction non-Ready.
            throw IOException("Atomic replacement failed for ${target.name}", e)
        }
    }

    fun delete(file: File) {
        if (file.isDirectory || !file.delete()) throw IOException("Could not delete file ${file.name}")
    }

    fun deleteIfExists(file: File): Boolean {
        if (file.isDirectory) throw IOException("Expected a file: ${file.name}")
        // delete first also handles dangling symbolic links without java.nio.file APIs.
        if (file.delete()) return true
        if (!file.exists()) return false
        throw IOException("Could not delete file ${file.name}")
    }

    fun isContained(root: File, child: File): Boolean {
        val base = root.canonicalPath
        val path = child.canonicalPath
        val prefix = if (base.endsWith(File.separator)) base else base + File.separator
        return path != base && path.startsWith(prefix)
    }
}
