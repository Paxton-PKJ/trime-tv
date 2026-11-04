package com.osfans.trime.ime.tv.setup

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.coroutineScope

private class MigrationFixture {
    val root = Files.createTempDirectory("tv-migration").toFile()
    val user = File(root, "user").apply { mkdirs() }
    val shared = File(root, "shared").apply { mkdirs() }
    val backups = File(root, "files/tv-migrations")
    val custom = File(user, "default.custom.yaml").apply {
        writeText("# user's config\npatch:\n  menu/page_size: 9\n  schema_list:\n    - schema: luna_pinyin\n  ascii_composer/good_old_caps_lock: true\n")
    }
    val database = File(user, "luna_pinyin.userdb/000001.log").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1, 9, 5, 42)) }
    val legacy = File(shared, "luna_pinyin.schema.yaml").apply { writeText("old schema") }
    val original = listOf(custom, database, legacy).associateWith { TvRimeMigration.sha256(it) }
    fun migration(available: Long = Long.MAX_VALUE, assets: Long = 0, compilation: Long = 100,
        checkpoint: (TvRimeMigration.Phase) -> Unit = {}) =
        TvRimeMigration(backups, mapOf("user" to user, "shared" to shared), "test-app", "2026-10-27", compilation,
            availableBytes = { available }, checkpoint = checkpoint, managedAssetsBytes = assets, fileOps = jvmTvRimeFileOps())
    fun checkOriginals() { original.forEach { (file, sha) -> TvRimeMigration.sha256(file) shouldBe sha } }
    fun close() { root.deleteRecursively() }
}

private class InterruptedFileBackend(private val f: MigrationFixture, private val interruption: TvRimeMigration.Phase) : TvRimeSetupBackend {
    val migration = f.migration()
    var externalSource = f.custom.readText()
    var imports = 0
    private var interruptOnce = true
    private var ready = false
    override suspend fun prepareStorage() {}
    override suspend fun quiesceAndFlush() { ready = false }
    override suspend fun importExternalToLocalIfConfigured() { imports++; f.custom.writeText(externalSource) }
    override suspend fun pendingMigrationPhase() = migration.pendingPhase
    override suspend fun backupAndMigrate() = migration.begin("luna_pinyin")
    override suspend fun syncManagedAssets() {
        if ((migration.pendingPhase?.ordinal ?: -1) < TvRimeMigration.Phase.AssetsSynced.ordinal) {
            f.legacy.delete()
            File(f.shared, "tv_pinyin.schema.yaml").writeText("new schema")
            if (interruptOnce && interruption == TvRimeMigration.Phase.BackedUp) {
                interruptOnce = false; throw SetupException("ASSETS_INTERRUPTED")
            }
        }
        migration.advance(TvRimeMigration.Phase.AssetsSynced)
    }
    override suspend fun deployAndSelectTvSchema() {
        if (interruptOnce && interruption == TvRimeMigration.Phase.AssetsSynced) {
            interruptOnce = false; throw SetupException("DEPLOY_INTERRUPTED")
        }
        ready = true; migration.advance(TvRimeMigration.Phase.Deployed)
    }
    override suspend fun syncUserDataAndAwait() = true
    override suspend fun exportExternalIfConfigured() = true
    override suspend fun isTvRuntimeReady(dictionaryVersion: String) = ready
    override suspend fun verifyTvSchema() = ready
    override suspend fun markVerified() { migration.complete() }
    override suspend fun restore(backupId: String) { migration.restore(backupId) }
    override suspend fun verifyRestoredBackup(backupId: String) = migration.load(backupId).oldSchema
}

class TvRimeMigrationTest : StringSpec({
    "fresh安装无可备份文件时只写一次Complete清单且下次冷启动不再迁移" {
        val root = Files.createTempDirectory("tv-fresh-once").toFile()
        try {
            val user = File(root, "user").apply { mkdirs() }
            val shared = File(root, "shared").apply { mkdirs() }
            val backup = File(root, "files/migrations")
            val phases = mutableListOf<TvRimeMigration.Phase>()
            val m = TvRimeMigration(backup, mapOf("user" to user, "shared" to shared), "app", "2026-10-27", 0,
                checkpoint = { phases += it }, fileOps = jvmTvRimeFileOps())
            val id = m.begin(".default")!!
            m.load(id).phase shouldBe TvRimeMigration.Phase.Complete
            m.load(id).entries.size shouldBe 0
            phases shouldBe emptyList()
            File(user, "default.custom.yaml").exists() shouldBe false
            m.advance(TvRimeMigration.Phase.AssetsSynced); m.advance(TvRimeMigration.Phase.Deployed); m.complete()
            phases shouldBe emptyList()
            m.isComplete() shouldBe true
            m.begin(".default") shouldBe null
            // DataManager then creates the same patch without a trailing newline.
            File(user, "default.custom.yaml").writeText(listOf("patch:", "  schema_list:", "    - schema: tv_pinyin").joinToString("\n"))
            File(user, "tv_pinyin.userdb").mkdirs(); File(user, "tv_pinyin.userdb/CURRENT").writeText("x")
            m.begin(".default") shouldBe null
            m.activeId shouldBe id
        } finally { root.deleteRecursively() }
    }
    "空间不足在复制删除修改前失败且原SHA保持" {
        val f = MigrationFixture()
        try {
            shouldThrow<SetupException> { f.migration(available = 0).begin("luna_pinyin") }.code shouldBe "INSUFFICIENT_SPACE"
            f.checkOriginals(); f.backups.exists() shouldBe false
        } finally { f.close() }
    }
    "fresh安装即使没有旧文件也为完整新assets和暂存预检空间" {
        val root = Files.createTempDirectory("tv-fresh-space").toFile()
        try {
            val user = File(root, "user").apply { mkdirs() }
            val shared = File(root, "shared").apply { mkdirs() }
            val backup = File(root, "files/migrations")
            val m = TvRimeMigration(backup, mapOf("user" to user, "shared" to shared), "app", "version", 0,
                availableBytes = { 1000 }, managedAssetsBytes = 10000, fileOps = jvmTvRimeFileOps())
            shouldThrow<SetupException> { m.begin(".default") }.code shouldBe "INSUFFICIENT_SPACE"
            backup.exists() shouldBe false
            user.listFiles()!!.size shouldBe 0
            shared.listFiles()!!.size shouldBe 0
        } finally { root.deleteRecursively() }
    }
    "小旧库大新assets不能只按旧文件或固定编译预算放行" {
        val f = MigrationFixture()
        try {
            shouldThrow<SetupException> { f.migration(available = 10000, assets = 1000000, compilation = 0).begin("luna_pinyin") }
                .code shouldBe "INSUFFICIENT_SPACE"
            f.checkOriginals(); f.backups.exists() shouldBe false
        } finally { f.close() }
    }
    listOf(TvRimeMigration.Phase.BackedUp, TvRimeMigration.Phase.AssetsSynced).forEach { phase ->
        "${phase}后中断重试不导入已变化外部源而保留原事务patch与备份" {
            coroutineScope {
                val f = MigrationFixture()
                try {
                    val backend = InterruptedFileBackend(f, phase)
                    val originalExternal = backend.externalSource
                    val setup = TvRimeSetupCoordinator(backend, this) { it() }
                    (setup.ensureReady(SetupRequest(SetupReason.Activity)) is TvRimeSetupState.Failed) shouldBe true
                    val id = backend.migration.activeId!!
                    backend.migration.pendingPhase shouldBe phase
                    backend.externalSource = "patch:\n  menu/page_size: 999\n  schema_list: [changed_external]\n"
                    // A new coordinator represents a process restart over the same durable files.
                    val restarted = TvRimeSetupCoordinator(backend, this) { it() }
                    (restarted.ensureReady(SetupRequest(SetupReason.Retry)) is TvRimeSetupState.Ready) shouldBe true
                    backend.imports shouldBe 1
                    backend.migration.activeId shouldBe id
                    File(f.backups, "$id/files/user/default.custom.yaml").readText() shouldBe originalExternal
                    f.custom.readText().contains("menu/page_size: 9") shouldBe true
                    f.custom.readText().contains("999") shouldBe false
                    f.custom.readText().contains("schema: tv_pinyin") shouldBe true
                } finally { f.close() }
            }
        }
    }
    "最小patch保留其他键和用户词频原件可按manifest完全恢复" {
        val f = MigrationFixture()
        try {
            val m = f.migration()
            val id = m.begin("luna_pinyin")!!
            f.custom.readText().contains("menu/page_size: 9") shouldBe true
            f.custom.readText().contains("ascii_composer/good_old_caps_lock: true") shouldBe true
            f.custom.readText().contains("schema: tv_pinyin") shouldBe true
            TvRimeMigration.sha256(f.database) shouldBe f.original.getValue(f.database)
            f.legacy.delete(); f.database.writeText("new data")
            val extraLog = File(f.database.parentFile, "000099.log").apply { writeText("half deployed log") }
            val extraSchema = File(f.shared, "tv_pinyin.schema.yaml").apply { writeText("new schema") }
            m.restore(id)
            f.checkOriginals(); m.verifyRestoredFiles(id) shouldBe true
            extraLog.exists() shouldBe false; extraSchema.exists() shouldBe false
            f.migration().restoredId shouldBe id
            f.migration().restoredVerifiedSchema shouldBe null
            m.markRestoredVerified(id, "luna_pinyin")
            f.migration().restoredVerifiedSchema shouldBe "luna_pinyin"
            m.beginExplicitRetry()
            f.migration().retryGateActive shouldBe true
            f.migration().restoredVerifiedSchema shouldBe null
            m.verifySnapshot(id).oldSchema shouldBe "luna_pinyin"
        } finally { f.close() }
    }
    TvRimeMigration.Phase.entries.forEach { interrupted ->
        "${interrupted.name}中断重启幂等使用原备份并仅验证后Complete" {
            val f = MigrationFixture()
            try {
                var hit = false
                val m = f.migration { phase -> if (phase == interrupted) { hit = true; throw IllegalStateException("power loss") } }
                shouldThrow<IllegalStateException> {
                    m.begin("luna_pinyin")
                    m.advance(TvRimeMigration.Phase.AssetsSynced)
                    m.advance(TvRimeMigration.Phase.Deployed)
                    m.complete()
                }
                hit shouldBe true
                val id = m.activeId!!
                val restarted = f.migration()
                val result = restarted.begin("luna_pinyin")
                if (interrupted == TvRimeMigration.Phase.Complete) result shouldBe null else result shouldBe id
                restarted.advance(TvRimeMigration.Phase.AssetsSynced)
                restarted.advance(TvRimeMigration.Phase.Deployed)
                restarted.complete()
                restarted.isComplete() shouldBe true
                restarted.verifySnapshot(id).entries.size shouldBe 3
                restarted.restore(id)
                f.checkOriginals()
            } finally { f.close() }
        }
    }
    "损坏副本使restore在改任何原件前拒绝" {
        val f = MigrationFixture()
        try {
            val m = f.migration(); val id = m.begin("luna_pinyin")!!
            val before = f.custom.readText()
            File(f.backups, "$id/files/shared/luna_pinyin.schema.yaml").writeText("corrupt")
            shouldThrow<SetupException> { m.restore(id) }.code shouldBe "BACKUP_CHECKSUM_FAILED"
            f.custom.readText() shouldBe before
            m.restoredId shouldBe null
        } finally { f.close() }
    }
    "已完成迁移后新导入的用户patch原件仍先备份且重复导入复用" {
        val f = MigrationFixture()
        try {
            val m = f.migration(); val first = m.begin("luna_pinyin")!!
            m.advance(TvRimeMigration.Phase.AssetsSynced); m.advance(TvRimeMigration.Phase.Deployed); m.complete()
            val imported = "patch:\n  menu/page_size: 12\n  schema_list:\n    - schema: another_schema\n"
            f.custom.writeText(imported)
            val second = m.begin("another_schema")!!
            (first == second) shouldBe false
            File(f.backups, "$second/files/user/default.custom.yaml").readText() shouldBe imported
            m.advance(TvRimeMigration.Phase.AssetsSynced); m.advance(TvRimeMigration.Phase.Deployed); m.complete()
            f.custom.writeText(imported)
            m.begin("another_schema") shouldBe null
            m.activeId shouldBe second
        } finally { f.close() }
    }
    "损坏manifest被拒绝而原文件保持" {
        val f = MigrationFixture()
        try {
            val m = f.migration(); val id = m.begin("luna_pinyin")!!
            val manifest = File(f.backups, "$id/manifest")
            manifest.appendText("tampered")
            shouldThrow<SetupException> { m.restore(id) }.code shouldBe "MANIFEST_INVALID"
        } finally { f.close() }
    }
    "合法SHA但越界manifest路径仍在写入前拒绝" {
        val f = MigrationFixture()
        try {
            val m = f.migration(); val id = m.begin("luna_pinyin")!!
            val manifest = File(f.backups, "$id/manifest")
            val body = manifest.readText().substringAfter('\n').replace("default.custom.yaml", "../escape.yaml")
            val sha = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
            manifest.writeText("$sha\n$body")
            shouldThrow<SetupException> { m.restore(id) }.code shouldBe "BACKUP_PATH_REJECTED"
            File(f.root, "escape.yaml").exists() shouldBe false
        } finally { f.close() }
    }
    "patch保持CRLF且重复执行无变化" {
        val original = "patch:\r\n  menu/page_size: 7\r\n  schema_list: [luna_pinyin]\r\nother: keep\r\n"
        val patched = TvRimeMigration.patchSchemaList(original)
        patched shouldBe "patch:\r\n  menu/page_size: 7\r\n  schema_list:\r\n    - schema: tv_pinyin\r\nother: keep\r\n"
        TvRimeMigration.patchSchemaList(patched) shouldBe patched
    }
    "内联patch拒绝而不重写用户配置" {
        shouldThrow<SetupException> { TvRimeMigration.patchSchemaList("patch: {menu/page_size: 9}\n") }.code shouldBe "CUSTOM_PATCH_UNSUPPORTED"
    }
})
