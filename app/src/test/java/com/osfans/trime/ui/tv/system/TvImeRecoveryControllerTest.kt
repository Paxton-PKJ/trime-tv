// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv.system

import io.kotest.core.spec.style.StringSpec
import org.junit.Assert.*

private val device = DeviceIdentity(29, "test-brand", "test-model")
private val systemA = ImeTarget("sys/a", "System A", "sys", true, true)
private val systemB = ImeTarget("sys/b", "System B", "sys", true, true)
private val thirdParty = ImeTarget("third/ime", "Third party", "third", false, true)
private val self = ImeTarget("self/ime", "TV", "self", false, true)
private fun snapshot(defaultId: String? = self.id, targets: List<ImeTarget> = listOf(self, systemA, systemB)) =
    ImeSnapshot(self.id, defaultId, targets, device, 123L)

private class MemoryValues : RecoveryValues {
    val values = mutableMapOf<String, String>()
    override fun read(key: String) = values[key]
    override fun write(key: String, value: String) { values[key] = value }
}
private class FakeGateway(
    var facts: ImeSnapshot = snapshot(),
    var enableResult: SystemLaunch = SystemLaunch.Opened,
    var systemSettingsResult: SystemLaunch = SystemLaunch.Opened,
) : TvImeSystemGateway {
    var systemSettingsCalls = 0
    override fun snapshot() = facts
    override fun openEnablePage() = enableResult
    override fun openPicker() = SystemLaunch.Opened
    override fun openSystemSettings(): SystemLaunch {
        systemSettingsCalls++
        return systemSettingsResult
    }
    override fun switchFromCurrentIme(targetId: String) = SystemLaunch.Opened
}

class TvImeRecoveryControllerTest : StringSpec({
    "third party baseline is distinct from current system recovery candidates" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        store.captureIfAbsent(snapshot(thirdParty.id, listOf(self, thirdParty, systemA)))
        val controller = TvImeRecoveryController(FakeGateway(), store)
        controller.recoveryRoute(snapshot()) shouldEqual RecoveryRoute.Choose(listOf(systemA, systemB))
        assertTrue(controller.recoveryDescription(snapshot()).contains("切换前输入法：Third party（第三方）"))
    }
    "unknown baseline and two systems never choose first automatically" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        store.captureIfAbsent(snapshot())
        TvImeRecoveryController(FakeGateway(), store).recoveryRoute(snapshot()) shouldEqual
            RecoveryRoute.Choose(listOf(systemA, systemB))
    }
    "recorded system now disabled must be enabled first using current facts" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        store.captureIfAbsent(snapshot(systemA.id))
        val disabled = systemA.copy(enabled = false)
        TvImeRecoveryController(FakeGateway(), store).recoveryRoute(snapshot(targets = listOf(self, disabled))) shouldEqual
            RecoveryRoute.Enable(disabled)
    }
    "uninstalled baseline offers current systems and explains missing target" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        store.captureIfAbsent(snapshot(systemA.id))
        val current = snapshot(targets = listOf(self, systemB))
        val controller = TvImeRecoveryController(FakeGateway(), store)
        controller.recoveryRoute(current) shouldEqual RecoveryRoute.Choose(listOf(systemB))
        assertTrue(controller.recoveryDescription(current).contains("已卸载或不可见"))
    }
    "no system IME retains an unavailable recovery route" {
        val controller = TvImeRecoveryController(FakeGateway(), PersistentTvImeRecoveryStore(MemoryValues()))
        assertTrue(controller.recoveryRoute(snapshot(targets = listOf(self, thirdParty))) is RecoveryRoute.Unavailable)
    }
    "opened request never completes until real default matches" {
        val gateway = FakeGateway()
        val controller = TvImeRecoveryController(gateway, PersistentTvImeRecoveryStore(MemoryValues()))
        controller.openPicker() shouldEqual SystemLaunch.Opened
        assertFalse(controller.isSelected(gateway.snapshot(), systemA.id))
        gateway.facts = snapshot(systemA.id)
        assertTrue(controller.isSelected(gateway.snapshot(), systemA.id))
        assertFalse(controller.isSelected(snapshot(defaultId = ""), ""))
    }
    "first unknown survives recreation and is never supplemented by later default" {
        for (initial in listOf(snapshot(), snapshot(null), snapshot("invisible/id"))) {
            val values = MemoryValues()
            val saved = PersistentTvImeRecoveryStore(values).captureIfAbsent(initial)
            assertNull(saved.beforeSwitch)
            val reopened = PersistentTvImeRecoveryStore(values)
            reopened.captureIfAbsent(snapshot(systemA.id)) shouldEqual saved
            reopened.read() shouldEqual saved
        }
    }
    "persisted baseline keeps all original device target and diagnostic facts" {
        val values = MemoryValues()
        val original = snapshot(systemA.id).copy(diagnostics = listOf("self unavailable"))
        val saved = PersistentTvImeRecoveryStore(values).captureIfAbsent(original)
        PersistentTvImeRecoveryStore(values).read() shouldEqual ImeRecoveryBaseline(systemA, original)
        saved.snapshot.capturedAtMillis shouldEqual 123L
    }
    "confirmed original system is preferred and follows its current label and status" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        store.captureIfAbsent(snapshot(systemA.id))
        val renamed = systemA.copy(label = "Renamed")
        TvImeRecoveryController(FakeGateway(), store).recoveryRoute(snapshot(targets = listOf(self, renamed, systemB))) shouldEqual
            RecoveryRoute.Switch(renamed)
    }
    "empty or invisible self never invents a baseline" {
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        assertNull(store.captureIfAbsent(snapshot(systemA.id).copy(selfId = "")).beforeSwitch)
    }
    "capabilities persist by device and opening picker does not prove switching or DPAD" {
        val values = MemoryValues()
        val store = PersistentTvImeRecoveryStore(values)
        val controller = TvImeRecoveryController(FakeGateway(), store)
        controller.openEnablePage() shouldEqual SystemLaunch.Opened
        controller.openPicker() shouldEqual SystemLaunch.Opened
        controller.recordCapability(ImeCapability.Restore, CapabilityStatus.Passed, CapabilitySource.PhysicalRemote, "default verified")
        val records = TvImeRecoveryController(FakeGateway(), PersistentTvImeRecoveryStore(values)).capabilities(device)
        records.first { it.capability == ImeCapability.EnablePage }.status shouldEqual CapabilityStatus.Passed
        records.first { it.capability == ImeCapability.PickerSwitch }.status shouldEqual CapabilityStatus.Untested
        records.first { it.capability == ImeCapability.Dpad }.status shouldEqual CapabilityStatus.Untested
        records.first { it.capability == ImeCapability.Restore }.source shouldEqual CapabilitySource.PhysicalRemote
        assertTrue(controller.capabilities(device.copy(brand = "other")).all { it.status == CapabilityStatus.Untested })
    }
    "corrupt persisted baseline is reported and never overwritten" {
        val values = MemoryValues()
        values.write("baseline.v1", "broken")
        assertThrows(IllegalStateException::class.java) { PersistentTvImeRecoveryStore(values).captureIfAbsent(snapshot(systemA.id)) }
        values.read("baseline.v1") shouldEqual "broken"
    }
    "switch gate rejects activity stale default disabled missing and invisible self" {
        assertFalse(canSwitchFromCurrentIme(snapshot(), systemA.id, false))
        assertFalse(canSwitchFromCurrentIme(snapshot(systemB.id), systemA.id, true))
        assertFalse(canSwitchFromCurrentIme(snapshot(targets = listOf(self, systemA.copy(enabled = false))), systemA.id, true))
        assertFalse(canSwitchFromCurrentIme(snapshot(), "missing", true))
        assertFalse(canSwitchFromCurrentIme(snapshot().copy(selfId = ""), systemA.id, true))
        assertTrue(canSwitchFromCurrentIme(snapshot(), systemA.id, true))
    }
    "verification records restore only after observed default and reports failed attempt" {
        val gateway = FakeGateway()
        val controller = TvImeRecoveryController(gateway, PersistentTvImeRecoveryStore(MemoryValues()))
        assertFalse(controller.verifySelection(systemA.id, ImeCapability.Restore, CapabilitySource.CurrentImeService))
        controller.capabilities(device).first { it.capability == ImeCapability.Restore }.status shouldEqual CapabilityStatus.Failed
        gateway.facts = snapshot(systemA.id)
        assertTrue(controller.verifySelection(systemA.id, ImeCapability.Restore, CapabilitySource.CurrentImeService))
        controller.capabilities(device).first { it.capability == ImeCapability.Restore }.status shouldEqual CapabilityStatus.Passed
    }
    "stale default for a removed or disabled target cannot complete recovery" {
        val controller = TvImeRecoveryController(FakeGateway(), PersistentTvImeRecoveryStore(MemoryValues()))
        assertFalse(controller.isSelected(snapshot(systemA.id, listOf(self)), systemA.id))
        assertFalse(controller.isSelected(snapshot(systemA.id, listOf(self, systemA.copy(enabled = false))), systemA.id))
    }
    "openSystemSettings delegates to gateway without marking EnablePage as passed" {
        val gateway = FakeGateway(enableResult = SystemLaunch.Unavailable, systemSettingsResult = SystemLaunch.Opened)
        val store = PersistentTvImeRecoveryStore(MemoryValues())
        val controller = TvImeRecoveryController(gateway, store)
        controller.openEnablePage() shouldEqual SystemLaunch.Unavailable
        controller.openSystemSettings() shouldEqual SystemLaunch.Opened
        gateway.systemSettingsCalls shouldEqual 1
        controller.capabilities(device).first { it.capability == ImeCapability.EnablePage }.status shouldEqual CapabilityStatus.Failed
    }
})

private infix fun Any?.shouldEqual(expected: Any?) = assertEquals(expected, this)
