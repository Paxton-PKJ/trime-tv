// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import com.osfans.trime.ime.tv.focus.TvLetterLayout
import com.osfans.trime.ime.tv.setup.SetupStage
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ui.tv.system.CapabilitySource
import com.osfans.trime.ui.tv.system.CapabilityStatus
import com.osfans.trime.ui.tv.system.ImeCapability
import com.osfans.trime.ui.tv.system.ImeSnapshot
import com.osfans.trime.ui.tv.system.RecoveryRoute
import com.osfans.trime.ui.tv.system.SystemLaunch

enum class TvTone { Neutral, Accent, Success, Warning, Error }

enum class TvSystemAction { EnablePage, Picker, SystemSettings }

enum class TvStepStatus { Completed, Active, Warning, Error, Pending }

data class TvStepperItem(
    val number: Int,
    val title: String,
    val detail: String,
    val status: TvStepStatus,
)

fun formatSetupStageLabel(stage: SetupStage): String = when (stage) {
    SetupStage.StoragePreparing -> "准备存储"
    SetupStage.Migrating -> "备份与迁移"
    SetupStage.Syncing -> "同步资源"
    SetupStage.Deploying -> "编译词库"
    SetupStage.Verifying -> "验证输入引擎"
}

fun setupStageProgressIndex(stage: SetupStage): Int = when (stage) {
    SetupStage.StoragePreparing -> 0
    SetupStage.Migrating -> 1
    SetupStage.Syncing -> 2
    SetupStage.Deploying -> 3
    SetupStage.Verifying -> 4
}

fun buildSetupStepper(state: TvRimeSetupState, facts: ImeSnapshot): List<TvStepperItem> {
    val setup = setupFacts(state, facts)
    val step = setupStep(setup)
    val prepareStatus = when {
        setup.setupReady -> TvStepStatus.Completed
        state is TvRimeSetupState.Failed -> TvStepStatus.Error
        state is TvRimeSetupState.RestoredBackup -> TvStepStatus.Warning
        else -> TvStepStatus.Active
    }
    val prepareDetail = when {
        setup.setupReady -> "已就绪"
        state is TvRimeSetupState.Working -> formatSetupStageLabel(state.stage)
        state is TvRimeSetupState.RestoredBackup -> "已恢复备份"
        state is TvRimeSetupState.Failed -> "准备失败"
        else -> "核实中"
    }
    val enableStatus = when {
        setup.enabled && setup.setupReady -> TvStepStatus.Completed
        setup.enabled -> TvStepStatus.Completed
        step == TvSetupStep.Enable -> TvStepStatus.Active
        else -> TvStepStatus.Pending
    }
    val enableDetail = when {
        setup.enabled -> "已启用"
        step == TvSetupStep.Enable -> "待启用"
        else -> "等待前置"
    }
    val selectStatus = when {
        setup.selected && setup.enabled -> TvStepStatus.Completed
        step == TvSetupStep.Select -> TvStepStatus.Active
        else -> TvStepStatus.Pending
    }
    val selectDetail = when {
        setup.selected && setup.enabled -> "已设为默认"
        step == TvSetupStep.Select -> "待选择"
        else -> "等待前置"
    }
    val testStatus = if (step == TvSetupStep.Test) TvStepStatus.Active else TvStepStatus.Pending
    val testDetail = if (step == TvSetupStep.Test) "可测试" else "等待前置"
    return listOf(
        TvStepperItem(1, "准备词库", prepareDetail, prepareStatus),
        TvStepperItem(2, "启用输入法", enableDetail, enableStatus),
        TvStepperItem(3, "设为默认", selectDetail, selectStatus),
        TvStepperItem(4, "测试输入", testDetail, testStatus),
    )
}

fun resolveImeLabel(id: String?, snapshot: ImeSnapshot): String {
    if (id.isNullOrBlank()) return "未设置"
    return snapshot.installed.firstOrNull { it.id == id }?.label?.takeIf { it.isNotBlank() } ?: id
}

fun summarizeRecoveryRoute(route: RecoveryRoute): String = when (route) {
    is RecoveryRoute.Switch -> "优先恢复：${route.target.label}"
    is RecoveryRoute.Enable -> "需先启用：${route.target.label}"
    is RecoveryRoute.Choose -> "可选 ${route.targets.size} 个系统/预装输入法"
    is RecoveryRoute.Unavailable -> "未找到可见系统输入法，可打开设置或查看 ADB 帮助"
}

data class TvSettingsPresentation(
    val defaultModeLabel: String,
    val layoutLabel: String,
    val fontLabel: String,
    val fontSubtitle: String,
    val heightLabel: String,
    val soundLabel: String,
    val previewHeightFraction: Float,
    val previewRow1Keys: List<String>,
    val previewRow2Keys: List<String>,
    val previewSummary: String,
    val isPhoneDefault: Boolean,
    val isLargeFont: Boolean,
)

fun buildSettingsPresentation(settings: TvSettings): TvSettingsPresentation {
    val isPhone = settings.defaultMode == TvDefaultMode.Phone
    val isLarge = settings.font == TvFontPreset.Large
    val isQwerty = settings.layout == TvLetterLayout.Qwerty
    val modeLabel = if (isPhone) "手机" else "拼音"
    val layoutLabel = if (isQwerty) "26 键（QWERTY）" else "顺序（ABC）"
    val fontLabel = if (isLarge) "大字" else "标准"
    val fontSubtitle = "按键 ${settings.font.keySp}sp · 候选词 ${settings.font.candidateSp}sp"
    val heightLabel = "${settings.heightPercent}%"
    val soundLabel = if (settings.sound) "开" else "关"
    val row1 = if (isQwerty) listOf("Q", "W", "E", "R", "T", "Y", "U") else listOf("A", "B", "C", "D", "E", "F", "G")
    val row2 = if (isQwerty) listOf("A", "S", "D", "F", "G", "H", "J") else listOf("J", "K", "L", "M", "N", "O", "P")
    val summary = "${if (isPhone) "手机扫码优先" else "拼音优先"} · ${settings.heightPercent}% · ${if (isLarge) "大字号" else "标准字号"} · ${if (settings.sound) "按键音开" else "静音"}"
    return TvSettingsPresentation(
        defaultModeLabel = modeLabel,
        layoutLabel = layoutLabel,
        fontLabel = fontLabel,
        fontSubtitle = fontSubtitle,
        heightLabel = heightLabel,
        soundLabel = soundLabel,
        previewHeightFraction = settings.heightPercent / 100f,
        previewRow1Keys = row1,
        previewRow2Keys = row2,
        previewSummary = summary,
        isPhoneDefault = isPhone,
        isLargeFont = isLarge,
    )
}

fun formatCapabilityLabel(capability: ImeCapability): String = when (capability) {
    ImeCapability.EnablePage -> "系统启用页"
    ImeCapability.Enable -> "启用输入法"
    ImeCapability.PickerSwitch -> "选择器切换"
    ImeCapability.Restore -> "恢复系统输入法"
    ImeCapability.Dpad -> "遥控器操作"
}

fun formatCapabilityStatusLabel(status: CapabilityStatus): String = when (status) {
    CapabilityStatus.Passed -> "通过"
    CapabilityStatus.Failed -> "失败"
    CapabilityStatus.Untested -> "未测"
}

fun formatCapabilitySourceLabel(source: CapabilitySource): String = when (source) {
    CapabilitySource.None -> "无记录"
    CapabilitySource.AppSystemUi -> "应用/系统界面"
    CapabilitySource.CurrentImeService -> "输入法服务"
    CapabilitySource.PhysicalRemote -> "实体遥控器"
    CapabilitySource.Adb -> "ADB"
    CapabilitySource.SharedClient -> "共享客户端"
}

fun formatTvVersionBadge(rawVersion: String): String {
    val trimmed = rawVersion.trim().trimStart('v', 'V')
    return if (trimmed.isEmpty()) "v0" else "v$trimmed"
}

fun resolveSetupFocusId(
    previousStep: TvSetupStep?,
    currentStep: TvSetupStep,
    hadPrimaryAction: Boolean,
    hasPrimaryAction: Boolean,
    previousFocusId: Int,
    primaryId: Int,
    editorId: Int,
): Int {
    if (previousStep != null && (previousStep != currentStep || (!hadPrimaryAction && hasPrimaryAction))) {
        return if (currentStep == TvSetupStep.Test) editorId else primaryId
    }
    return previousFocusId
}

fun formatSystemLaunchNotice(
    action: TvSystemAction,
    result: SystemLaunch,
): Pair<String, TvTone> = when (action) {
    TvSystemAction.EnablePage -> when (result) {
        SystemLaunch.Opened ->
            "已打开系统输入法启用页，请开启本输入法；返回后将按实际状态刷新。" to TvTone.Accent
        SystemLaunch.Unavailable ->
            "当前电视系统未提供标准输入法启用页，可点下方「打开电视通用设置」手动查找输入法管理，或查看右侧「诊断」中的 ADB 启用说明。" to TvTone.Warning
        SystemLaunch.Denied ->
            "系统拒绝打开输入法启用页，可尝试进入电视通用设置手动开启，或查看右侧「诊断」中的 ADB 启用说明。" to TvTone.Warning
    }
    TvSystemAction.Picker -> when (result) {
        SystemLaunch.Opened ->
            "已请求系统输入法选择器；切换完成后返回此页自动核实。" to TvTone.Accent
        SystemLaunch.Unavailable ->
            "当前电视系统未提供输入法选择器，可尝试在电视通用设置中切换，或查看右侧「诊断」中的 ADB 说明。" to TvTone.Warning
        SystemLaunch.Denied ->
            "系统拒绝打开输入法选择器，可尝试在电视通用设置中切换，或查看右侧「诊断」中的 ADB 说明。" to TvTone.Warning
    }
    TvSystemAction.SystemSettings -> when (result) {
        SystemLaunch.Opened ->
            "已打开电视通用设置，请在「通用 / 输入法」中启用本输入法；返回后将按实际状态刷新。" to TvTone.Accent
        SystemLaunch.Unavailable ->
            "无法打开电视通用设置，请用遥控器手动进入系统设置，或查看右侧「诊断」中的 ADB 启用说明。" to TvTone.Warning
        SystemLaunch.Denied ->
            "系统拒绝打开电视通用设置，请用遥控器手动进入系统设置，或查看右侧「诊断」中的 ADB 启用说明。" to TvTone.Warning
    }
}
