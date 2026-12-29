// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import com.osfans.trime.ime.tv.focus.TvLetterLayout
import com.osfans.trime.ime.tv.setup.SetupFailure
import com.osfans.trime.ime.tv.setup.SetupStage
import com.osfans.trime.ime.tv.setup.TvRimeSetupCoordinator
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ui.tv.system.CapabilitySource
import com.osfans.trime.ui.tv.system.CapabilityStatus
import com.osfans.trime.ui.tv.system.DeviceIdentity
import com.osfans.trime.ui.tv.system.ImeCapability
import com.osfans.trime.ui.tv.system.ImeSnapshot
import com.osfans.trime.ui.tv.system.ImeTarget
import com.osfans.trime.ui.tv.system.RecoveryRoute
import com.osfans.trime.ui.tv.system.SystemLaunch
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TvPagePresentationTest : StringSpec({
    val device = DeviceIdentity(29, "brand", "model")
    val selfTarget = ImeTarget("self/ime", "Trime TV", "self", false, true)
    val sysA = ImeTarget("sys/a", "系统输入法", "sys", true, true)
    val sysB = ImeTarget("sys/b", "备用输入法", "sys2", true, false)
    val readyState = TvRimeSetupState.Ready(TvRimeSetupCoordinator.SCHEMA_ID, TvRimeSetupCoordinator.DICTIONARY_VERSION)

    "setup stage labels and progress indices cover all stages in order" {
        SetupStage.entries.map(::setupStageProgressIndex) shouldBe listOf(0, 1, 2, 3, 4)
        formatSetupStageLabel(SetupStage.StoragePreparing) shouldBe "准备存储"
        formatSetupStageLabel(SetupStage.Migrating) shouldBe "备份与迁移"
        formatSetupStageLabel(SetupStage.Syncing) shouldBe "同步资源"
        formatSetupStageLabel(SetupStage.Deploying) shouldBe "编译词库"
        formatSetupStageLabel(SetupStage.Verifying) shouldBe "验证输入引擎"
    }

    "stepper reflects working, failed, restored, enable, select, and test states accurately" {
        val disabled = ImeSnapshot("self/ime", "sys/a", listOf(selfTarget.copy(enabled = false), sysA), device, 1L)
        val working = buildSetupStepper(TvRimeSetupState.Working(SetupStage.Deploying), disabled)
        working.map { it.status } shouldBe listOf(
            TvStepStatus.Active,
            TvStepStatus.Pending,
            TvStepStatus.Pending,
            TvStepStatus.Pending,
        )
        working[0].detail shouldBe "编译词库"

        val failed = buildSetupStepper(
            TvRimeSetupState.Failed(SetupFailure(SetupStage.Deploying, "ERR", true, "b1")),
            disabled,
        )
        failed[0].status shouldBe TvStepStatus.Error
        failed[0].detail shouldBe "准备失败"

        val restored = buildSetupStepper(TvRimeSetupState.RestoredBackup("luna_pinyin", "b1"), disabled)
        restored[0].status shouldBe TvStepStatus.Warning
        restored[0].detail shouldBe "已恢复备份"

        val enable = buildSetupStepper(readyState, disabled)
        enable.map { it.status } shouldBe listOf(
            TvStepStatus.Completed,
            TvStepStatus.Active,
            TvStepStatus.Pending,
            TvStepStatus.Pending,
        )
        enable[1].detail shouldBe "待启用"

        val selectSnap = ImeSnapshot("self/ime", "sys/a", listOf(selfTarget, sysA), device, 1L)
        val select = buildSetupStepper(readyState, selectSnap)
        select.map { it.status } shouldBe listOf(
            TvStepStatus.Completed,
            TvStepStatus.Completed,
            TvStepStatus.Active,
            TvStepStatus.Pending,
        )
        select[2].detail shouldBe "待选择"

        val testSnap = ImeSnapshot("self/ime", "self/ime", listOf(selfTarget, sysA), device, 1L)
        val test = buildSetupStepper(readyState, testSnap)
        test.map { it.status } shouldBe listOf(
            TvStepStatus.Completed,
            TvStepStatus.Completed,
            TvStepStatus.Completed,
            TvStepStatus.Active,
        )
        test[3].detail shouldBe "可测试"
    }

    "resolveImeLabel returns installed label, falls back to id, and handles blank or null" {
        val snap = ImeSnapshot("self/ime", "sys/a", listOf(selfTarget, sysA), device, 1L)
        resolveImeLabel("sys/a", snap) shouldBe "系统输入法"
        resolveImeLabel("unknown/ime", snap) shouldBe "unknown/ime"
        resolveImeLabel("", snap) shouldBe "未设置"
        resolveImeLabel(null, snap) shouldBe "未设置"
    }

    "summarizeRecoveryRoute formats all four routes cleanly" {
        summarizeRecoveryRoute(RecoveryRoute.Switch(sysA)) shouldBe "优先恢复：系统输入法"
        summarizeRecoveryRoute(RecoveryRoute.Enable(sysB)) shouldBe "需先启用：备用输入法"
        summarizeRecoveryRoute(RecoveryRoute.Choose(listOf(sysA, sysB))) shouldBe "可选 2 个系统/预装输入法"
        summarizeRecoveryRoute(RecoveryRoute.Unavailable("none")) shouldBe "未找到可见系统输入法，可打开设置或查看 ADB 帮助"
    }

    "buildSettingsPresentation matches default and customized settings presets" {
        val defaults = buildSettingsPresentation(TvSettings())
        defaults.defaultModeLabel shouldBe "拼音"
        defaults.layoutLabel shouldBe "26 键（QWERTY）"
        defaults.fontLabel shouldBe "标准"
        defaults.fontSubtitle shouldBe "按键 22sp · 候选词 24sp"
        defaults.heightLabel shouldBe "40%"
        defaults.soundLabel shouldBe "关"
        defaults.previewHeightFraction shouldBe 0.40f
        defaults.previewRow1Keys shouldBe listOf("Q", "W", "E", "R", "T", "Y", "U")
        defaults.previewRow2Keys shouldBe listOf("A", "S", "D", "F", "G", "H", "J")
        defaults.previewSummary shouldBe "拼音优先 · 40% · 标准字号 · 静音"
        defaults.isPhoneDefault shouldBe false
        defaults.isLargeFont shouldBe false

        val custom = buildSettingsPresentation(
            TvSettings(TvDefaultMode.Phone, 45, TvFontPreset.Large, true, TvLetterLayout.Alphabet),
        )
        custom.defaultModeLabel shouldBe "手机"
        custom.layoutLabel shouldBe "顺序（ABC）"
        custom.fontLabel shouldBe "大字"
        custom.fontSubtitle shouldBe "按键 26sp · 候选词 28sp"
        custom.heightLabel shouldBe "45%"
        custom.soundLabel shouldBe "开"
        custom.previewHeightFraction shouldBe 0.45f
        custom.previewRow1Keys shouldBe listOf("A", "B", "C", "D", "E", "F", "G")
        custom.previewRow2Keys shouldBe listOf("J", "K", "L", "M", "N", "O", "P")
        custom.previewSummary shouldBe "手机扫码优先 · 45% · 大字号 · 按键音开"
        custom.isPhoneDefault shouldBe true
        custom.isLargeFont shouldBe true
    }

    "capability labels format enum values for diagnostics dialog" {
        ImeCapability.entries.map(::formatCapabilityLabel) shouldBe listOf(
            "系统启用页",
            "启用输入法",
            "选择器切换",
            "恢复系统输入法",
            "遥控器操作",
        )
        CapabilityStatus.entries.map(::formatCapabilityStatusLabel) shouldBe listOf("通过", "失败", "未测")
        CapabilitySource.entries.map(::formatCapabilitySourceLabel) shouldBe listOf(
            "无记录",
            "应用/系统界面",
            "输入法服务",
            "实体遥控器",
            "ADB",
            "共享客户端",
        )
    }

    "formatTvVersionBadge avoids duplicate v prefix" {
        formatTvVersionBadge("v0.1.0-beta.1-6-g98dd588d") shouldBe "v0.1.0-beta.1-6-g98dd588d"
        formatTvVersionBadge("0.1.0-beta.1") shouldBe "v0.1.0-beta.1"
        formatTvVersionBadge("V1.2.3") shouldBe "v1.2.3"
        formatTvVersionBadge("   ") shouldBe "v0"
    }

    "resolveSetupFocusId advances focus to primary action or editor only on step or action transition" {
        val primary = 0x4d401
        val settings = 0x4d402
        val editor = 0x4d405

        // Prepare (Working, no primary) -> Enable (has primary) moves focus off SETTINGS to PRIMARY.
        resolveSetupFocusId(
            previousStep = TvSetupStep.Prepare,
            currentStep = TvSetupStep.Enable,
            hadPrimaryAction = false,
            hasPrimaryAction = true,
            previousFocusId = settings,
            primaryId = primary,
            editorId = editor,
        ) shouldBe primary

        // Prepare (Working, no primary) -> Prepare (Failed, retry button appears) moves focus to PRIMARY.
        resolveSetupFocusId(
            previousStep = TvSetupStep.Prepare,
            currentStep = TvSetupStep.Prepare,
            hadPrimaryAction = false,
            hasPrimaryAction = true,
            previousFocusId = settings,
            primaryId = primary,
            editorId = editor,
        ) shouldBe primary

        // Enable -> Select moves focus to PRIMARY.
        resolveSetupFocusId(
            previousStep = TvSetupStep.Enable,
            currentStep = TvSetupStep.Select,
            hadPrimaryAction = true,
            hasPrimaryAction = true,
            previousFocusId = settings,
            primaryId = primary,
            editorId = editor,
        ) shouldBe primary

        // Select -> Test moves focus to TEST_EDITOR.
        resolveSetupFocusId(
            previousStep = TvSetupStep.Select,
            currentStep = TvSetupStep.Test,
            hadPrimaryAction = true,
            hasPrimaryAction = true,
            previousFocusId = primary,
            primaryId = primary,
            editorId = editor,
        ) shouldBe editor

        // Same-step refresh in Test preserves focus on SETTINGS.
        resolveSetupFocusId(
            previousStep = TvSetupStep.Test,
            currentStep = TvSetupStep.Test,
            hadPrimaryAction = true,
            hasPrimaryAction = true,
            previousFocusId = settings,
            primaryId = primary,
            editorId = editor,
        ) shouldBe settings

        // Initial render (previousStep == null) preserves previousFocusId.
        resolveSetupFocusId(
            previousStep = null,
            currentStep = TvSetupStep.Test,
            hadPrimaryAction = false,
            hasPrimaryAction = true,
            previousFocusId = settings,
            primaryId = primary,
            editorId = editor,
        ) shouldBe settings
    }

    "formatSystemLaunchNotice returns localized copy and accurate tone for all combinations" {
        for (action in TvSystemAction.entries) {
            for (result in SystemLaunch.entries) {
                val (message, tone) = formatSystemLaunchNotice(action, result)
                message.contains("Opened") shouldBe false
                message.contains("Unavailable") shouldBe false
                message.contains("Denied") shouldBe false
                message.isNotBlank() shouldBe true
                tone shouldBe if (result == SystemLaunch.Opened) TvTone.Accent else TvTone.Warning
            }
        }
        formatSystemLaunchNotice(TvSystemAction.EnablePage, SystemLaunch.Unavailable).first
            .contains("打开电视通用设置") shouldBe true
        formatSystemLaunchNotice(TvSystemAction.EnablePage, SystemLaunch.Unavailable).first
            .contains("诊断") shouldBe true
    }
})
