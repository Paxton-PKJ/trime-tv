// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv.system

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import com.osfans.trime.ime.core.TrimeInputMethodService

data class ImeTarget(val id: String, val label: String, val packageName: String, val system: Boolean, val enabled: Boolean)
data class DeviceIdentity(val api: Int, val brand: String, val model: String)
data class ImeSnapshot(
    val selfId: String,
    val defaultId: String?,
    val installed: List<ImeTarget>,
    val device: DeviceIdentity,
    val capturedAtMillis: Long,
    val diagnostics: List<String> = emptyList(),
)

/** Opened means only that Android accepted the request. Query a new snapshot on return. */
enum class SystemLaunch { Opened, Unavailable, Denied }

interface TvImeSystemGateway {
    fun snapshot(): ImeSnapshot
    fun openEnablePage(): SystemLaunch
    fun openPicker(): SystemLaunch
    fun openSystemSettings(): SystemLaunch = SystemLaunch.Unavailable
    fun switchFromCurrentIme(targetId: String): SystemLaunch
}

/** Keep the actual service context when constructed by the IME; an Activity can only open system UI. */
class AndroidTvImeSystemGateway(private val context: Context) : TvImeSystemGateway {
    private val manager get() = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    override fun snapshot(): ImeSnapshot {
        val diagnostics = mutableListOf<String>()
        val imm = try {
            manager
        } catch (e: RuntimeException) {
            diagnostics += "InputMethodManager unavailable: ${e.javaClass.simpleName}"
            null
        }
        if (imm == null) diagnostics += "InputMethodManager unavailable"
        val installed = try {
            imm?.inputMethodList.orEmpty()
        } catch (e: RuntimeException) {
            diagnostics += "Installed IMEs unavailable: ${e.javaClass.simpleName}"
            emptyList()
        }
        val enabledIds = try {
            imm?.enabledInputMethodList.orEmpty().map { it.id }.toSet()
        } catch (e: RuntimeException) {
            diagnostics += "Enabled IMEs unavailable: ${e.javaClass.simpleName}"
            emptySet()
        }
        val selfComponent = ComponentName(context, TrimeInputMethodService::class.java)
        // Do not synthesize an ID when the service is absent or hidden by the system.
        val selfId = installed.firstOrNull {
            ComponentName(it.packageName, it.serviceName) == selfComponent
        }?.id.orEmpty()
        if (selfId.isEmpty()) diagnostics += "This IME is not visible in the installed IME list"
        val defaultId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.takeIf { it.isNotBlank() }
        } catch (e: RuntimeException) {
            diagnostics += "Default IME unavailable: ${e.javaClass.simpleName}"
            null
        }
        if (defaultId == null) diagnostics += "Default IME is unknown"
        if (defaultId != null && installed.none { it.id == defaultId }) {
            diagnostics += "Default IME is not visible in the installed IME list"
        }
        val targets = installed.map { info ->
            val label = try {
                info.loadLabel(context.packageManager)?.toString()?.takeIf { it.isNotBlank() } ?: info.id
            } catch (e: RuntimeException) {
                diagnostics += "Label unavailable for ${info.id}: ${e.javaClass.simpleName}"
                info.id
            }
            val flags = info.serviceInfo.applicationInfo.flags
            ImeTarget(
                info.id, label, info.packageName,
                flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                info.id in enabledIds,
            )
        }
        return ImeSnapshot(
            selfId, defaultId, targets, DeviceIdentity(Build.VERSION.SDK_INT, Build.BRAND, Build.MODEL),
            System.currentTimeMillis(), diagnostics,
        )
    }

    override fun openEnablePage(): SystemLaunch = launch {
        val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    override fun openSystemSettings(): SystemLaunch = launch {
        val intent = Intent(Settings.ACTION_SETTINGS)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    override fun openPicker(): SystemLaunch = launch {
        val imm = manager ?: return SystemLaunch.Unavailable
        imm.showInputMethodPicker()
    }

    override fun switchFromCurrentIme(targetId: String): SystemLaunch {
        val service = context as? InputMethodService ?: return SystemLaunch.Denied
        val facts = snapshot()
        if (!canSwitchFromCurrentIme(facts, targetId, true)) return SystemLaunch.Denied
        return launch {
            // A service object without an attached IME window is not a usable current IME context.
            if (service.window.window?.attributes?.token == null) return SystemLaunch.Denied
            service.switchInputMethod(targetId)
        }
    }

    private inline fun launch(action: () -> Unit): SystemLaunch = try {
        action()
        SystemLaunch.Opened
    } catch (_: ActivityNotFoundException) {
        SystemLaunch.Unavailable
    } catch (_: SecurityException) {
        SystemLaunch.Denied
    } catch (_: RuntimeException) {
        SystemLaunch.Unavailable
    }
}

internal fun canSwitchFromCurrentIme(snapshot: ImeSnapshot, targetId: String, fromCurrentImeService: Boolean): Boolean =
    fromCurrentImeService && snapshot.selfId.isNotBlank() && snapshot.defaultId == snapshot.selfId &&
        snapshot.installed.any { it.id == snapshot.selfId } &&
        targetId.isNotBlank() && snapshot.installed.any { it.id == targetId && it.enabled }
