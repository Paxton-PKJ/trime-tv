// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ime.tv.setup.SetupReason
import com.osfans.trime.ime.tv.setup.SetupRequest
import com.osfans.trime.ime.tv.setup.SetupStage
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ui.tv.system.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every refresh uses current Android facts. No completion flag is written. */
abstract class TvPageActivity : ComponentActivity() {
    protected val gateway by lazy { AndroidTvImeSystemGateway(this) }
    protected val store by lazy { PersistentTvImeRecoveryStore(this) }
    protected val recovery by lazy { TvImeRecoveryController(gateway, store) }
    protected lateinit var body: LinearLayout
    protected var snapshot: ImeSnapshot? = null
    private var returnFocus = 0
    private var pendingRecovery: String? = null
    protected var notice = ""
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        returnFocus = savedInstanceState?.getInt("focus") ?: 0
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 24)
            setBackgroundColor(Color.rgb(20, 28, 40))
        }
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(body) })
        lifecycleScope.launch {
            RimeDaemon.tvSetup.state.collect { if (snapshot != null) refresh() }
        }
    }
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val facts = gateway.snapshot()
            runCatching { withContext(Dispatchers.IO) { store.captureIfAbsent(facts) } }
                .onFailure { notice = "恢复基线保存失败：${it.javaClass.simpleName}" }
            pendingRecovery?.let {
                notice = runCatching {
                    if (recovery.verifySelection(it, ImeCapability.Restore, CapabilitySource.AppSystemUi)) "已核实实际默认输入法：$it" else "系统尚未切换到恢复目标；可重试或打开系统设置。"
                }.getOrElse { "恢复能力记录保存失败；实际默认输入法：${facts.defaultId ?: "未知"}。" }
                pendingRecovery = null
            }
            refresh()
            if (RimeDaemon.tvSetup.state.value is TvRimeSetupState.Ready) {
                RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Activity))
            }
        }
    }
    override fun onPause() { returnFocus = currentFocus?.id ?: returnFocus; super.onPause() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("focus", currentFocus?.id ?: returnFocus); super.onSaveInstanceState(outState) }
    protected fun refresh() {
        val focused = currentFocus?.id ?: returnFocus
        snapshot = gateway.snapshot()
        // Preserve the standard editor and its content while only system facts are unchanged.
        render(snapshot!!)
        val focus = body.findViewById<View>(focused)?.takeIf { it.isFocusable } ?: (0 until body.childCount).map { body.getChildAt(it) }.firstOrNull { it.isFocusable }
        focus?.requestFocus()
    }
    protected abstract fun render(facts: ImeSnapshot)
    protected fun title(text: String) { body.addView(TextView(this).apply { this.text = text; textSize = 24f; setTextColor(Color.WHITE); setPadding(8, 12, 8, 12) }) }
    protected fun button(id: Int, text: String, action: () -> Unit): Button = Button(this).apply {
        this.id = id; this.text = text; isFocusable = true
        setOnClickListener { returnFocus = id; action() }
        body.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    protected fun launchResult(result: SystemLaunch) { notice = "系统请求：$result；返回后按实际状态刷新。" }
    protected fun recoveryDescription(facts: ImeSnapshot) = runCatching { recovery.recoveryDescription(facts) }
        .getOrElse { "恢复记录不可读取：${it.javaClass.simpleName}。可打开系统输入法设置，按当前系统/预装候选恢复。" }
    protected fun commonActions(facts: ImeSnapshot, settings: Boolean) {
        if (!settings) button(SETTINGS, getString(R.string.tv_settings_title)) { startActivity(Intent(this, TvSettingsActivity::class.java)) }
        button(RECOVERY, getString(R.string.tv_recovery_title)) { showRecovery(gateway.snapshot()) }
        button(DIAGNOSTICS, "诊断") {
            AlertDialog.Builder(this).setTitle(R.string.tv_diagnostics_title).setMessage(
                "词库：${RimeDaemon.tvSetup.state.value}\n默认：${facts.defaultId}\n本应用：${facts.selfId}\n" +
                    recoveryDescription(facts) + "\n" + facts.diagnostics.joinToString("\n") + "\n" +
                    runCatching { recovery.capabilities(facts.device).joinToString("\n") { "${it.capability}: ${it.status} (${it.source})" } }.getOrElse { "能力记录不可读取" } + "\n" + recovery.developerRecoveryHelp(),
            ).setPositiveButton("返回", null).show()
        }
        if (notice.isNotEmpty()) title(notice)
    }
    private fun showRecovery(facts: ImeSnapshot) {
        val route = runCatching { recovery.recoveryRoute(facts) }.getOrElse {
            RecoveryRoute.Choose(facts.installed.filter { it.system && it.id != facts.selfId })
        }
        val targets = when (route) {
            is RecoveryRoute.Switch -> listOf(route.target)
            is RecoveryRoute.Enable -> listOf(route.target)
            is RecoveryRoute.Choose -> route.targets
            is RecoveryRoute.Unavailable -> emptyList()
        }
        val dialog = AlertDialog.Builder(this).setTitle("恢复系统输入法").setMessage(recoveryDescription(facts))
        if (targets.isEmpty()) dialog.setPositiveButton("系统输入法设置") { _, _ -> launchResult(recovery.openEnablePage()) }
        else dialog.setPositiveButton("选择恢复目标") { _, _ ->
            AlertDialog.Builder(this).setTitle("选择系统/预装输入法").setItems(targets.map { it.label + if (it.enabled) "" else "（先启用）" }.toTypedArray()) { _, index ->
                val target = targets[index]
                pendingRecovery = target.id
                launchResult(if (target.enabled) recovery.openPicker() else recovery.openEnablePage())
            }.setNegativeButton("返回", null).show()
        }
        dialog.setNegativeButton("返回", null).show()
    }
    companion object {
        const val PRIMARY = 0x4d401
        const val SETTINGS = 0x4d402
        const val RECOVERY = 0x4d403
        const val DIAGNOSTICS = 0x4d404
        const val TEST_EDITOR = 0x4d405
    }
}

class TvSetupActivity : TvPageActivity() {
    private var editor: EditText? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Activity)) }
    }
    override fun render(facts: ImeSnapshot) {
        val oldEditor = editor
        (oldEditor?.parent as? LinearLayout)?.removeView(oldEditor)
        body.removeAllViews()
        title(getString(R.string.tv_setup_title))
        val state = RimeDaemon.tvSetup.state.value
        when (setupStep(setupFacts(state, facts))) {
            TvSetupStep.Prepare -> {
                title(when (state) {
                    is TvRimeSetupState.Failed -> "词库准备失败：${state.error.code}"
                    is TvRimeSetupState.RestoredBackup -> "已恢复旧备份（${state.schemaId}），尚未就绪；请重试 TV 词库。"
                    is TvRimeSetupState.Working -> "正在准备词库：" + when (state.stage) {
                        SetupStage.StoragePreparing -> "准备存储"
                        SetupStage.Migrating -> "备份与迁移"
                        SetupStage.Syncing -> "同步资源"
                        SetupStage.Deploying -> "编译词库"
                        SetupStage.Verifying -> "验证输入引擎"
                    }
                    else -> "正在核实词库版本，请重试 TV 词库。"
                })
                if (state is TvRimeSetupState.Failed || state is TvRimeSetupState.RestoredBackup) button(PRIMARY, "重试 TV 词库") {
                    lifecycleScope.launch { RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Retry)) }
                }
                (state as? TvRimeSetupState.Failed)?.error?.backupId?.let { backup ->
                    button(0x4d406, "恢复迁移前备份") { lifecycleScope.launch { RimeDaemon.tvSetup.restoreBackup(backup) } }
                }
            }
            TvSetupStep.Enable -> {
                title("词库已准备。请在系统设置启用本输入法，返回后核实。")
                button(PRIMARY, "打开系统输入法启用页") { launchResult(recovery.openEnablePage()) }
            }
            TvSetupStep.Select -> {
                title("已启用。选择本输入法前，请先了解恢复路线。\n${recoveryDescription(facts)}")
                button(PRIMARY, "选择默认输入法") {
                    AlertDialog.Builder(this).setTitle("切换与恢复").setMessage(recoveryDescription(facts))
                        .setPositiveButton("打开选择器") { _, _ -> launchResult(recovery.openPicker()) }.setNegativeButton("返回", null).show()
                }
            }
            TvSetupStep.Test -> {
                title("词库、启用和默认状态已核实。确认测试框后使用方向键输入。")
                editor = oldEditor ?: EditText(this).apply {
                    id = TEST_EDITOR; hint = getString(R.string.tv_test_hint); setTextColor(Color.WHITE); textSize = 24f
                    inputType = android.text.InputType.TYPE_CLASS_TEXT
                    isSaveEnabled = false
                    if (intent.getBooleanExtra(EXTRA_PAIR, false)) privateImeOptions = "tv_phone_pair"
                }
                body.addView(editor, LinearLayout.LayoutParams(-1, -2))
                button(PRIMARY, if (intent.getBooleanExtra(EXTRA_PAIR, false)) "打开输入法并重新配对" else "打开输入法测试") {
                    editor?.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        commonActions(facts, false)
    }
    companion object { const val EXTRA_PAIR = "tv_pair_new_editor" }
}
