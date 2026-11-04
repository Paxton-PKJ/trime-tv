package com.osfans.trime.ime.tv.setup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** JVM platform adapter for Android's same-directory POSIX rename contract. No copy/delete fallback. */
internal fun jvmTvRimeFileOps(): TvRimeFileOps = TvRimeFileOps { source, target ->
    Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

class TvRimeFileOpsTest : StringSpec({
    "同目录原子替换已存在文件保留完整新字节并移除临时名" {
        val root = Files.createTempDirectory("tv-file-ops").toFile()
        try {
            val target = File(root, "manifest").apply { writeText("old complete manifest") }
            val temp = File(root, "manifest.tmp").apply { writeText("new complete manifest") }
            val expected = TvRimeMigration.sha256(temp)
            jvmTvRimeFileOps().atomicReplace(temp, target)
            TvRimeMigration.sha256(target) shouldBe expected
            temp.exists() shouldBe false
        } finally { root.deleteRecursively() }
    }
    "rename失败不删除旧文件也不回退成覆盖复制" {
        val root = Files.createTempDirectory("tv-rename-failure").toFile()
        try {
            val target = File(root, "config").apply { writeText("user original") }
            val temp = File(root, "config.tmp").apply { writeText("new config") }
            val original = TvRimeMigration.sha256(target)
            val failure = IOException("simulated POSIX rename failure")
            val ops = TvRimeFileOps { _, _ -> throw failure }
            shouldThrow<IOException> { ops.atomicReplace(temp, target) }.cause shouldBe failure
            TvRimeMigration.sha256(target) shouldBe original
            temp.readText() shouldBe "new config"
        } finally { root.deleteRecursively() }
    }
    "拒绝非同目录临时替换且不调用平台rename" {
        val root = Files.createTempDirectory("tv-cross-directory").toFile()
        try {
            val target = File(root, "config").apply { writeText("original") }
            val source = File(root, "other/config.tmp").apply { parentFile.mkdirs(); writeText("new") }
            var invoked = false
            val ops = TvRimeFileOps { _, _ -> invoked = true }
            shouldThrow<IOException> { ops.atomicReplace(source, target) }
            invoked shouldBe false
            target.readText() shouldBe "original"
        } finally { root.deleteRecursively() }
    }
    "canonical路径边界拒绝根目录邻近前缀与越界路径" {
        val root = Files.createTempDirectory("tv-path-boundary").toFile()
        try {
            val base = File(root, "shared").apply { mkdirs() }
            val ops = jvmTvRimeFileOps()
            ops.isContained(base, File(base, "nested/file.yaml")) shouldBe true
            ops.isContained(base, base) shouldBe false
            ops.isContained(base, File(root, "shared-other/file.yaml")) shouldBe false
            ops.isContained(base, File(base, "../outside.yaml")) shouldBe false
        } finally { root.deleteRecursively() }
    }
    "文件删除区分不存在与失败并拒绝误删目录" {
        val root = Files.createTempDirectory("tv-file-delete").toFile()
        try {
            val ops = jvmTvRimeFileOps()
            val file = File(root, "restored").apply { writeText("marker") }
            ops.deleteIfExists(file) shouldBe true
            ops.deleteIfExists(file) shouldBe false
            shouldThrow<IOException> { ops.delete(file) }
            val dir = File(root, "keep-directory").apply { mkdirs() }
            shouldThrow<IOException> { ops.deleteIfExists(dir) }
            dir.isDirectory shouldBe true
        } finally { root.deleteRecursively() }
    }
    "manifest替换失败保留原manifest及用户SHA并能幂等重试" {
        val root = Files.createTempDirectory("tv-manifest-rename").toFile()
        try {
            val user = File(root, "user").apply { mkdirs() }
            val shared = File(root, "shared").apply { mkdirs() }
            val custom = File(user, "default.custom.yaml").apply { writeText("patch:\n  schema_list: [luna_pinyin]\n") }
            val original = TvRimeMigration.sha256(custom)
            val backups = File(root, "files/migrations").also { it.parentFile.mkdirs() }
            var preparedSha: String? = null
            val atomic = jvmTvRimeFileOps()
            val failing = TvRimeFileOps { source, target ->
                if (target.name == "manifest" && target.exists()) {
                    preparedSha = TvRimeMigration.sha256(target)
                    throw IOException("manifest replacement failed")
                }
                atomic.atomicReplace(source, target)
            }
            fun migration(ops: TvRimeFileOps) = TvRimeMigration(backups, mapOf("user" to user, "shared" to shared), "app", "version", 0, fileOps = ops)
            val first = migration(failing)
            shouldThrow<IOException> { first.begin("luna_pinyin") }
            val id = first.activeId!!
            TvRimeMigration.sha256(File(backups, "$id/manifest")) shouldBe preparedSha
            first.load(id).phase shouldBe TvRimeMigration.Phase.Prepared
            TvRimeMigration.sha256(custom) shouldBe original
            migration(atomic).begin("luna_pinyin") shouldBe id
            custom.readText().contains("schema: tv_pinyin") shouldBe true
        } finally { root.deleteRecursively() }
    }
})
