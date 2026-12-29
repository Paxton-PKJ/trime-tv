// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv.system

sealed interface RecoveryRoute {
    data class Enable(val target: ImeTarget) : RecoveryRoute
    data class Choose(val targets: List<ImeTarget>) : RecoveryRoute
    data class Switch(val target: ImeTarget) : RecoveryRoute
    data class Unavailable(val reason: String) : RecoveryRoute
}

enum class ImeCapability { EnablePage, Enable, PickerSwitch, Restore, Dpad }
enum class CapabilityStatus { Passed, Failed, Untested }
enum class CapabilitySource { None, AppSystemUi, CurrentImeService, PhysicalRemote, Adb, SharedClient }
data class ImeCapabilityRecord(
    val device: DeviceIdentity,
    val capability: ImeCapability,
    val status: CapabilityStatus,
    val source: CapabilitySource,
    val observedAtMillis: Long,
    val evidence: String,
)

class TvImeRecoveryController(
    val gateway: TvImeSystemGateway,
    val store: TvImeRecoveryStore,
    private val capabilityStore: TvImeCapabilityStore? = store as? TvImeCapabilityStore,
) {
    fun recoveryRoute(snapshot: ImeSnapshot): RecoveryRoute {
        val systems = snapshot.installed.filter { it.system && it.id != snapshot.selfId }.distinctBy { it.id }
        val original = store.read()?.beforeSwitch?.takeIf { it.system }
        val current = original?.let { old -> systems.firstOrNull { it.id == old.id && it.packageName == old.packageName } }
        if (current != null) return if (current.enabled) RecoveryRoute.Switch(current) else RecoveryRoute.Enable(current)
        return if (systems.isNotEmpty()) RecoveryRoute.Choose(systems) else RecoveryRoute.Unavailable(
            "未找到可见的系统输入法，普通恢复暂不支持。可打开系统输入法设置或查看开发者手动操作说明。",
        )
    }

    fun isSelected(snapshot: ImeSnapshot, targetId: String): Boolean =
        targetId.isNotBlank() && snapshot.defaultId == targetId &&
            snapshot.installed.any { it.id == targetId && it.enabled }

    fun recoveryDescription(snapshot: ImeSnapshot): String {
        val before = store.read()?.beforeSwitch
        val identity = when {
            before == null -> "切换前输入法：未知。系统/预装标记不代表厂商原默认。"
            before.system -> "切换前输入法：${before.label}（系统/预装）。"
            else -> "切换前输入法：${before.label}（第三方）。恢复系统输入法请另选系统/预装候选。"
        }
        val missing = before != null && snapshot.installed.none { it.id == before.id && it.packageName == before.packageName }
        val next = when (val route = recoveryRoute(snapshot)) {
            is RecoveryRoute.Enable -> "请先在系统设置启用 ${route.target.label}，返回后重新查询。"
            is RecoveryRoute.Switch -> "恢复目标：${route.target.label}；切换后将重新查询实际默认输入法。"
            is RecoveryRoute.Choose -> "请选择当前系统/预装输入法；不会自动认定任一候选为原厂默认。"
            is RecoveryRoute.Unavailable -> route.reason
        }
        return identity + (if (missing) " 原目标已卸载或不可见。" else " ") + next
    }

    fun openEnablePage(): SystemLaunch {
        val result = gateway.openEnablePage()
        recordCapability(
            ImeCapability.EnablePage,
            if (result == SystemLaunch.Opened) CapabilityStatus.Passed else CapabilityStatus.Failed,
            CapabilitySource.AppSystemUi, "启用页请求：$result；不代表启用或遥控器操作完成",
        )
        return result
    }

    fun openPicker(): SystemLaunch = gateway.openPicker()
    fun openSystemSettings(): SystemLaunch = gateway.openSystemSettings()
    fun switchFromCurrentIme(targetId: String): SystemLaunch = gateway.switchFromCurrentIme(targetId)

    /** Called after returning from system UI; the request result is deliberately not used as evidence. */
    fun verifySelection(targetId: String, capability: ImeCapability, source: CapabilitySource): Boolean {
        require(capability == ImeCapability.PickerSwitch || capability == ImeCapability.Restore)
        val snapshot = gateway.snapshot()
        val selected = isSelected(snapshot, targetId)
        capabilityStore?.recordCapability(ImeCapabilityRecord(
            snapshot.device, capability, if (selected) CapabilityStatus.Passed else CapabilityStatus.Failed,
            source, snapshot.capturedAtMillis, "实际默认：${snapshot.defaultId ?: "未知"}；目标：$targetId",
        ))
        return selected
    }

    /** Operator observations retain their source; ADB evidence never implies physical DPAD support. */
    fun recordCapability(capability: ImeCapability, status: CapabilityStatus, source: CapabilitySource, evidence: String) {
        val snapshot = gateway.snapshot()
        capabilityStore?.recordCapability(ImeCapabilityRecord(snapshot.device, capability, status, source, snapshot.capturedAtMillis, evidence))
    }

    fun capabilities(device: DeviceIdentity): List<ImeCapabilityRecord> {
        val recorded = capabilityStore?.readCapabilities().orEmpty().filter { it.device == device }.associateBy { it.capability }
        return ImeCapability.entries.map {
            recorded[it] ?: ImeCapabilityRecord(device, it, CapabilityStatus.Untested, CapabilitySource.None, 0, "未测")
        }
    }

    fun developerRecoveryHelp(): String =
        "普通系统入口不可用时，本设备暂不支持免 ADB 恢复。开发者可手动运行 adb shell ime list -s 查询真实 ID，" +
            "再使用 adb shell ime enable <ID> 和 adb shell ime set <ID>。App 不执行这些命令；请保留系统输入法。"
}
