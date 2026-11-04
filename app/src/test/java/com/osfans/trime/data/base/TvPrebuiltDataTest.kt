package com.osfans.trime.data.base

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Properties

/** In-memory symlinks: the JVM host cannot portably create real ones. */
private class FakeLinks : TvPrebuiltData.Links {
    val targets = mutableMapOf<String, String>()
    var symlinks = 0
    override fun readlink(link: File) = targets[link.path]?.takeIf { link.isFile }
    override fun symlink(target: String, link: File) { symlinks++; link.writeText("link"); targets[link.path] = target }
    override fun rename(source: File, target: File) {
        target.delete(); check(source.renameTo(target))
        targets[target.path] = targets.remove(source.path)!!
    }
}

private class PrebuiltFixture {
    val root: File = Files.createTempDirectory("tv-prebuilt").toFile()
    var libraryDir = File(root, "lib-a").apply { mkdirs() }
    val linkDir = File(root, "data/tv-prebuilt")
    val links = FakeLinks()
    val sizes = mapOf("tv_pinyin.table.bin" to ("libtvrime_table.so" to 60), "tv_pinyin.prism.bin" to ("libtvrime_prism.so" to 7),
        "default.yaml" to ("libtvrime_default.so" to 3))
    fun manifest(extra: Map<String, String> = emptyMap()) = Properties().apply {
        setProperty("id", "0123456789abcdef"); setProperty("librime", "33e78140")
        sizes.forEach { (name, v) -> setProperty(name, "${v.first}:${v.second}:" + "0".repeat(64)) }
        extra.forEach { (k, v) -> setProperty(k, v) }
    }
    fun install(dir: File = libraryDir) = sizes.values.forEach { (lib, bytes) -> File(dir, lib).writeBytes(ByteArray(bytes)) }
    fun data(manifest: Properties = manifest()) = TvPrebuiltData(manifest, libraryDir, linkDir, links)
    fun close() { root.deleteRecursively() }
}

class TvPrebuiltDataTest : StringSpec({
    "已安装产物逐一链接且重复冷启动不再创建链接" {
        val f = PrebuiltFixture()
        try {
            f.install()
            val data = f.data()
            data.link() shouldBe true
            data.isLinked() shouldBe true
            f.links.targets[File(f.linkDir, "tv_pinyin.table.bin").path] shouldBe File(f.libraryDir, "libtvrime_table.so").path
            f.links.symlinks shouldBe 3
            data.link() shouldBe true
            f.links.symlinks shouldBe 3
            data.stamp()["prebuilt.tv_pinyin.table.bin"] shouldBe "60"
            data.stamp()["prebuilt.id"] shouldBe "0123456789abcdef"
        } finally { f.close() }
    }
    "安装产物缺失或大小不符不链接也不报Ready" {
        val f = PrebuiltFixture()
        try {
            f.install()
            File(f.libraryDir, "libtvrime_prism.so").writeBytes(ByteArray(6))
            f.data().link() shouldBe false
            File(f.libraryDir, "libtvrime_prism.so").delete()
            f.data().link() shouldBe false
            f.data().isLinked() shouldBe false
        } finally { f.close() }
    }
    "升级后库目录变化时原子替换旧链接并清理多余文件" {
        val f = PrebuiltFixture()
        try {
            f.install()
            f.data().link() shouldBe true
            File(f.linkDir, "stale.bin").writeText("old")
            f.libraryDir = File(f.root, "lib-b").apply { mkdirs() }
            f.install()
            val data = f.data()
            data.isLinked() shouldBe false
            data.link() shouldBe true
            f.links.targets[File(f.linkDir, "default.yaml").path] shouldBe File(f.libraryDir, "libtvrime_default.so").path
            File(f.linkDir, "stale.bin").exists() shouldBe false
            f.linkDir.listFiles()!!.map { it.name }.sorted() shouldBe f.sizes.keys.sorted()
        } finally { f.close() }
    }
    "manifest拒绝越界名称、非法id和缺少词表" {
        val f = PrebuiltFixture()
        try {
            shouldThrow<IllegalArgumentException> { f.data(f.manifest(mapOf("../x.bin" to "libtvrime_x.so:1:0"))) }
            shouldThrow<IllegalArgumentException> { f.data(f.manifest(mapOf("evil.bin" to "../libc.so:1:0"))) }
            shouldThrow<IOException> { f.data(f.manifest(mapOf("id" to "not-hex"))) }
            val noTable = f.manifest().apply { remove("tv_pinyin.table.bin") }
            shouldThrow<IOException> { f.data(noTable) }
        } finally { f.close() }
    }
})
