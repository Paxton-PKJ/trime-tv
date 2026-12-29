// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.app.Dialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ime.tv.setup.SetupReason
import com.osfans.trime.ime.tv.setup.SetupRequest
import com.osfans.trime.ime.tv.setup.SetupStage
import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ui.tv.system.AndroidTvImeSystemGateway
import com.osfans.trime.ui.tv.system.CapabilitySource
import com.osfans.trime.ui.tv.system.CapabilityStatus
import com.osfans.trime.ui.tv.system.ImeCapability
import com.osfans.trime.ui.tv.system.ImeSnapshot
import com.osfans.trime.ui.tv.system.PersistentTvImeRecoveryStore
import com.osfans.trime.ui.tv.system.RecoveryRoute
import com.osfans.trime.ui.tv.system.SystemLaunch
import com.osfans.trime.ui.tv.system.TvImeRecoveryController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Every refresh uses current Android facts. No completion flag is written. */
abstract class TvPageActivity : ComponentActivity() {
    protected val gateway by lazy { AndroidTvImeSystemGateway(this) }
    protected val store by lazy { PersistentTvImeRecoveryStore(this) }
    protected val recovery by lazy { TvImeRecoveryController(gateway, store) }
    protected lateinit var body: LinearLayout
    protected var snapshot: ImeSnapshot? = null
    private var returnFocus = 0
    private var pendingRecovery: String? = null
    private var activeDialog: Dialog? = null
    protected var notice = ""
    protected var noticeTone: TvTone = TvTone.Accent

    protected fun setNotice(message: String, tone: TvTone = TvTone.Accent) {
        notice = message
        noticeTone = tone
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        returnFocus = savedInstanceState?.getInt("focus") ?: 0
        val wide = isWideTvLayout()
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            val padH = tvDp(if (wide) 36 else 18)
            val padV = tvDp(if (wide) 14 else 12)
            setPadding(padH, padV, padH, padV)
        }
        val frame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            val maxWidth = minOf(resources.displayMetrics.widthPixels, tvDp(1140))
            addView(
                body,
                FrameLayout.LayoutParams(
                    maxWidth,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL,
                ),
            )
        }
        setContentView(
            ScrollView(this).apply {
                isFillViewport = true
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                disableSystemFocusHighlight(this)
                clipChildren = false
                clipToPadding = false
                background = tvCanvasBackground()
                addView(frame, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            },
        )
        lifecycleScope.launch {
            RimeDaemon.tvSetup.state.collect { if (snapshot != null) refresh() }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val facts = gateway.snapshot()
            runCatching { withContext(Dispatchers.IO) { store.captureIfAbsent(facts) } }
                .onFailure { setNotice("恢复基线保存失败：${it.javaClass.simpleName}", TvTone.Warning) }
            pendingRecovery?.let {
                val (msg, tone) = runCatching {
                    if (recovery.verifySelection(it, ImeCapability.Restore, CapabilitySource.AppSystemUi)) {
                        "已核实实际默认输入法：${resolveImeLabel(it, gateway.snapshot())}" to TvTone.Success
                    } else {
                        "系统尚未切换到恢复目标；可重试或打开系统设置。" to TvTone.Warning
                    }
                }.getOrElse { "恢复能力记录保存失败；实际默认输入法：${facts.defaultId ?: "未知"}。" to TvTone.Warning }
                setNotice(msg, tone)
                pendingRecovery = null
            }
            refresh()
            if (RimeDaemon.tvSetup.state.value is TvRimeSetupState.Ready) {
                RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Activity))
            }
        }
    }

    override fun onPause() {
        returnFocus = currentFocus?.id ?: returnFocus
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("focus", currentFocus?.id ?: returnFocus)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroy()
    }

    protected fun isWideTvLayout(): Boolean = resources.configuration.screenWidthDp >= 720

    protected fun rememberFocus(id: Int) {
        returnFocus = id
    }

    protected open fun resolveRefreshFocusId(previousFocusId: Int): Int = previousFocusId

    protected fun refresh(preferredFocusId: Int? = null) {
        val focused = preferredFocusId ?: currentFocus?.id?.takeIf { it != View.NO_ID } ?: returnFocus
        snapshot = gateway.snapshot()
        // Preserve the standard editor and its content while only system facts are unchanged.
        render(snapshot!!)
        val targetFocus = resolveRefreshFocusId(focused)
        if (targetFocus != focused) {
            returnFocus = targetFocus
        }
        if (activeDialog?.isShowing != true) {
            restoreFocusTo(targetFocus)
        }
    }

    private fun restoreFocusTo(targetId: Int) {
        val focus = body.findViewById<View>(targetId)?.takeIf { it.isFocusable && it.visibility == View.VISIBLE }
            ?: findFirstFocusable(body)
        focus?.requestFocus()
    }

    protected fun showTvDialog(builder: (onDismiss: () -> Unit) -> Dialog) {
        activeDialog?.dismiss()
        lateinit var dialog: Dialog
        dialog = builder {
            body.post {
                if (activeDialog === dialog) {
                    activeDialog = null
                    restoreFocusTo(returnFocus)
                }
            }
        }
        activeDialog = dialog
    }

    protected abstract fun render(facts: ImeSnapshot)

    protected fun addHeader(
        titleText: String,
        subtitleText: String,
        statusLabel: String,
        statusTone: TvTone,
    ) {
        val wide = isWideTvLayout()
        val header = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.START
            setPadding(tvDp(2), 0, tvDp(2), tvDp(10))
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                FrameLayout(this@TvPageActivity).apply {
                    background = tvRoundedRect(
                        TvUiPalette.card,
                        tvDpF(12f),
                        tvDp(1).coerceAtLeast(1),
                        TvUiPalette.cardBorder,
                    )
                    setPadding(tvDp(5), tvDp(5), tvDp(5), tvDp(5))
                    addView(
                        ImageView(this@TvPageActivity).apply {
                            setImageResource(R.mipmap.ic_app_icon)
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                },
                LinearLayout.LayoutParams(tvDp(40), tvDp(40)).apply { marginEnd = tvDp(12) },
            )
            addView(
                LinearLayout(this@TvPageActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(this@TvPageActivity).apply {
                            text = "TRIME TV"
                            textSize = 11f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(TvUiPalette.accentText)
                            letterSpacing = 0.14f
                        },
                    )
                    addView(
                        TextView(this@TvPageActivity).apply {
                            text = titleText
                            textSize = if (wide) 22f else 20f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(TvUiPalette.textPrimary)
                            setSingleLine(true)
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                    addView(
                        TextView(this@TvPageActivity).apply {
                            text = subtitleText
                            textSize = 12.5f
                            setTextColor(TvUiPalette.textSecondary)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        val badges = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                tvStatusPill(this@TvPageActivity, statusLabel, statusTone, showDot = true),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = tvDp(8)
                },
            )
            addView(
                tvStatusPill(
                    this@TvPageActivity,
                    formatTvVersionBadge(BuildConfig.BUILD_VERSION_NAME),
                    TvTone.Neutral,
                    showDot = false,
                ),
            )
        }

        if (wide) {
            header.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = tvDp(14) })
            header.addView(badges, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            header.addView(left, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            header.addView(badges, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = tvDp(10) })
        }
        body.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    protected fun addNoticeIfPresent() {
        if (notice.isNotEmpty()) {
            body.addView(
                tvNoticeBanner(this, notice, noticeTone),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = tvDp(14)
                },
            )
        }
    }

    protected fun wireFocusLinks(leftIds: List<Int>, rightIds: List<Int>) {
        fun linkVertical(ids: List<Int>) {
            ids.forEachIndexed { index, id ->
                val view = body.findViewById<View>(id) ?: return@forEachIndexed
                if (index > 0) view.nextFocusUpId = ids[index - 1]
                if (index < ids.lastIndex) view.nextFocusDownId = ids[index + 1]
            }
        }
        linkVertical(leftIds)
        linkVertical(rightIds)
        if (leftIds.isNotEmpty() && rightIds.isNotEmpty()) {
            leftIds.forEachIndexed { index, id ->
                body.findViewById<View>(id)?.nextFocusRightId = rightIds[index.coerceAtMost(rightIds.lastIndex)]
            }
            rightIds.forEachIndexed { index, id ->
                body.findViewById<View>(id)?.nextFocusLeftId = leftIds[index.coerceAtMost(leftIds.lastIndex)]
            }
        }
    }

    protected fun launchResult(action: TvSystemAction, result: SystemLaunch) {
        val (message, tone) = formatSystemLaunchNotice(action, result)
        setNotice(message, tone)
    }

    protected fun recoveryDescription(facts: ImeSnapshot) = runCatching { recovery.recoveryDescription(facts) }
        .getOrElse { "恢复记录不可读取：${it.javaClass.simpleName}。可打开系统输入法设置，按当前系统/预装候选恢复。" }

    protected fun recoveryRouteSummary(facts: ImeSnapshot) = runCatching {
        summarizeRecoveryRoute(recovery.recoveryRoute(facts))
    }.getOrElse { "可打开系统输入法设置恢复" }

    protected fun showRecovery(facts: ImeSnapshot) {
        val route = runCatching { recovery.recoveryRoute(facts) }.getOrElse {
            RecoveryRoute.Choose(facts.installed.filter { it.system && it.id != facts.selfId })
        }
        val targets = when (route) {
            is RecoveryRoute.Switch -> listOf(route.target)
            is RecoveryRoute.Enable -> listOf(route.target)
            is RecoveryRoute.Choose -> route.targets
            is RecoveryRoute.Unavailable -> emptyList()
        }
        showTvDialog { onDismiss ->
            TvDialogs.showConfirmDialog(
                context = this,
                title = "恢复系统输入法",
                message = recoveryDescription(facts),
                positiveText = if (targets.isEmpty()) "系统输入法设置" else "选择恢复目标",
                negativeText = "返回",
                destructive = false,
                defaultFocusNegative = false,
                onConfirm = {
                    if (targets.isEmpty()) {
                        launchResult(TvSystemAction.EnablePage, recovery.openEnablePage())
                        refresh()
                    } else {
                        showTvDialog { onPickerDismiss ->
                            TvDialogs.showChoiceDialog(
                                context = this,
                                title = "选择系统/预装输入法",
                                subtitle = "选择后将打开系统启用页或选择器；返回后按实际默认状态核实。",
                                options = targets.map {
                                    TvDialogOption(it.label + if (it.enabled) "" else "（先启用）", it.id)
                                },
                                selectedIndex = -1,
                                negativeText = "返回",
                                onSelect = { index ->
                                    val target = targets[index]
                                    pendingRecovery = target.id
                                    if (target.enabled) {
                                        launchResult(TvSystemAction.Picker, recovery.openPicker())
                                    } else {
                                        launchResult(TvSystemAction.EnablePage, recovery.openEnablePage())
                                    }
                                    refresh()
                                },
                                onDismiss = onPickerDismiss,
                            )
                        }
                    }
                },
                onDismiss = onDismiss,
            )
        }
    }

    protected fun showDiagnostics(facts: ImeSnapshot) {
        val state = RimeDaemon.tvSetup.state.value
        val summaryRows = listOf(
            "词库状态" to state.toString(),
            "默认输入法" to "${resolveImeLabel(facts.defaultId, facts)}\n${facts.defaultId ?: "未知"}",
            "本应用 ID" to facts.selfId.ifBlank { "不可见" },
            "恢复说明" to recoveryDescription(facts),
        )
        val capabilityRows = runCatching {
            recovery.capabilities(facts.device).map { record ->
                val tone = when (record.status) {
                    CapabilityStatus.Passed -> TvTone.Success
                    CapabilityStatus.Failed -> TvTone.Error
                    CapabilityStatus.Untested -> TvTone.Neutral
                }
                val detail = "${formatCapabilityStatusLabel(record.status)} · ${formatCapabilitySourceLabel(record.source)}"
                Triple(formatCapabilityLabel(record.capability), detail, tone)
            }
        }.getOrElse { listOf(Triple("能力记录", "不可读取", TvTone.Error)) }

        showTvDialog { onDismiss ->
            TvDialogs.showDiagnosticsDialog(
                context = this,
                title = getString(R.string.tv_diagnostics_title),
                summaryRows = summaryRows,
                capabilityRows = capabilityRows,
                extraDiagnostics = facts.diagnostics,
                adbHelp = recovery.developerRecoveryHelp(),
                onDismiss = onDismiss,
            )
        }
    }

    companion object {
        const val PRIMARY = 0x4d401
        const val SETTINGS = 0x4d402
        const val RECOVERY = 0x4d403
        const val DIAGNOSTICS = 0x4d404
        const val TEST_EDITOR = 0x4d405
        const val SYSTEM_SETTINGS = 0x4d407
    }
}

class TvSetupActivity : TvPageActivity() {
    private var editor: EditText? = null
    private var lastStep: TvSetupStep? = null
    private var lastHadPrimary = false
    private var renderedStep = TvSetupStep.Prepare
    private var renderedHasPrimary = false
    private var showSystemSettingsFallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastStep = savedInstanceState?.getString(KEY_LAST_STEP)?.let { name ->
            runCatching { TvSetupStep.valueOf(name) }.getOrNull()
        }
        lastHadPrimary = savedInstanceState?.getBoolean(KEY_LAST_HAD_PRIMARY) ?: false
        showSystemSettingsFallback = savedInstanceState?.getBoolean(KEY_SYSTEM_SETTINGS_FALLBACK) ?: false
        lifecycleScope.launch { RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Activity)) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        lastStep?.let { outState.putString(KEY_LAST_STEP, it.name) }
        outState.putBoolean(KEY_LAST_HAD_PRIMARY, lastHadPrimary)
        outState.putBoolean(KEY_SYSTEM_SETTINGS_FALLBACK, showSystemSettingsFallback)
        super.onSaveInstanceState(outState)
    }

    override fun resolveRefreshFocusId(previousFocusId: Int): Int {
        val target = resolveSetupFocusId(
            previousStep = lastStep,
            currentStep = renderedStep,
            hadPrimaryAction = lastHadPrimary,
            hasPrimaryAction = renderedHasPrimary,
            previousFocusId = previousFocusId,
            primaryId = PRIMARY,
            editorId = TEST_EDITOR,
        )
        lastStep = renderedStep
        lastHadPrimary = renderedHasPrimary
        return target
    }

    override fun render(facts: ImeSnapshot) {
        val oldEditor = editor
        (oldEditor?.parent as? ViewGroup)?.removeView(oldEditor)
        body.removeAllViews()

        val state = RimeDaemon.tvSetup.state.value
        val sFacts = setupFacts(state, facts)
        val step = setupStep(sFacts)
        val wide = isWideTvLayout()
        val pairMode = intent.getBooleanExtra(EXTRA_PAIR, false)

        val (headerPill, headerTone) = when (step) {
            TvSetupStep.Prepare -> when (state) {
                is TvRimeSetupState.Failed -> "词库异常" to TvTone.Error
                is TvRimeSetupState.RestoredBackup -> "已恢复备份" to TvTone.Warning
                else -> "准备中" to TvTone.Accent
            }
            TvSetupStep.Enable -> "待系统启用" to TvTone.Warning
            TvSetupStep.Select -> "待设为默认" to TvTone.Warning
            TvSetupStep.Test -> if (pairMode) "扫码配对" to TvTone.Accent else "已就绪" to TvTone.Success
        }

        addHeader(
            titleText = getString(R.string.tv_setup_title),
            subtitleText = "仅需遥控器完成配置，可随时恢复系统输入法",
            statusLabel = headerPill,
            statusTone = headerTone,
        )
        body.addView(
            tvStepperBar(this, buildSetupStepper(state, facts), compact = !wide),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(14)
            },
        )
        addNoticeIfPresent()

        val heroCard = tvSurfaceCard(this, paddingH = 22, paddingV = 20)
        val leftInteractiveIds = mutableListOf<Int>()
        var hasPlainEditor = false

        when (step) {
            TvSetupStep.Prepare -> renderPrepareStep(heroCard, state, leftInteractiveIds)
            TvSetupStep.Enable -> renderEnableStep(heroCard, facts, leftInteractiveIds)
            TvSetupStep.Select -> renderSelectStep(heroCard, facts, leftInteractiveIds)
            TvSetupStep.Test -> {
                hasPlainEditor = true
                renderTestStep(heroCard, oldEditor, pairMode, leftInteractiveIds)
            }
        }

        val rightColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        rightColumn.addView(
            buildLiveFactsCard(state, sFacts, facts),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(14)
            },
        )
        val quickCard = tvSurfaceCard(this, paddingH = 14, paddingV = 14)
        quickCard.addView(tvSectionHeader(this, "快捷入口"))
        quickCard.addView(
            tvSettingRow(
                context = this,
                id = SETTINGS,
                iconRes = R.drawable.ic_baseline_settings_24,
                title = getString(R.string.tv_settings_title),
                subtitle = "输入方式、键盘高度、字号与布局",
                showChevron = true,
                iconTone = TvTone.Accent,
            ) {
                rememberFocus(SETTINGS)
                startActivity(Intent(this, TvSettingsActivity::class.java))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(8)
            },
        )
        quickCard.addView(
            tvSettingRow(
                context = this,
                id = RECOVERY,
                iconRes = R.drawable.ic_baseline_refresh_reversed_24,
                title = getString(R.string.tv_recovery_title),
                subtitle = recoveryRouteSummary(facts),
                showChevron = true,
                iconTone = TvTone.Warning,
            ) {
                rememberFocus(RECOVERY)
                showRecovery(gateway.snapshot())
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(8)
            },
        )
        quickCard.addView(
            tvSettingRow(
                context = this,
                id = DIAGNOSTICS,
                iconRes = R.drawable.ic_baseline_list_alt_24,
                title = "诊断",
                subtitle = "词库状态、系统能力与 ADB 帮助",
                showChevron = true,
                iconTone = TvTone.Neutral,
            ) {
                rememberFocus(DIAGNOSTICS)
                showDiagnostics(gateway.snapshot())
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        rightColumn.addView(quickCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val columns = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        if (wide) {
            columns.addView(heroCard, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.61f).apply { marginEnd = tvDp(18) })
            columns.addView(rightColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.39f))
        } else {
            columns.addView(heroCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = tvDp(14) })
            columns.addView(rightColumn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        body.addView(columns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(tvFooterHintBar(this), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val rightIds = listOf(SETTINGS, RECOVERY, DIAGNOSTICS)
        if (hasPlainEditor) {
            // Keep DPAD left/right available for cursor movement inside EditText.
            wireFocusLinks(leftInteractiveIds, rightIds)
            body.findViewById<View>(TEST_EDITOR)?.let { edit ->
                edit.nextFocusDownId = PRIMARY
                edit.nextFocusRightId = View.NO_ID
            }
            body.findViewById<View>(PRIMARY)?.nextFocusUpId = TEST_EDITOR
        } else {
            wireFocusLinks(leftInteractiveIds, rightIds)
        }
        renderedStep = step
        renderedHasPrimary = body.findViewById<View>(PRIMARY) != null
    }

    private data class PrepareHeroCopy(
        val pillText: String,
        val pillTone: TvTone,
        val heading: String,
        val detail: String,
    )

    private fun renderPrepareStep(card: LinearLayout, state: TvRimeSetupState, focusIds: MutableList<Int>) {
        val copy = when (state) {
            is TvRimeSetupState.Failed -> PrepareHeroCopy(
                "步骤 1 / 4 · 异常",
                TvTone.Error,
                "词库准备失败",
                "错误代码：${state.error.code}。可重试准备词库，或从迁移前备份恢复旧数据。",
            )
            is TvRimeSetupState.RestoredBackup -> PrepareHeroCopy(
                "步骤 1 / 4 · 已恢复备份",
                TvTone.Warning,
                "已恢复旧备份（${state.schemaId}）",
                "当前尚未就绪，按键与扫码暂不可用；请重试 TV 词库或恢复系统输入法。",
            )
            is TvRimeSetupState.Working -> PrepareHeroCopy(
                "步骤 1 / 4 · 词库准备",
                TvTone.Accent,
                "正在准备词库：${formatSetupStageLabel(state.stage)}",
                "内置预编译雾凇中文词库正在校验与加载，完成后会自动进入下一步。",
            )
            else -> PrepareHeroCopy(
                "步骤 1 / 4 · 词库核实",
                TvTone.Accent,
                "正在核实词库版本",
                "正在确认当前方案与预编译词库状态，请稍候。",
            )
        }
        addHeroIntro(card, copy.pillText, copy.pillTone, copy.heading, copy.detail)

        when (state) {
            is TvRimeSetupState.Working -> {
                card.addView(
                    tvIndeterminateProgress(this),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tvDp(8)).apply {
                        topMargin = tvDp(14)
                        bottomMargin = tvDp(14)
                    },
                )
                val activeIndex = setupStageProgressIndex(state.stage)
                val stageRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                SetupStage.entries.forEachIndexed { idx, stage ->
                    val (tone, mark) = when {
                        idx < activeIndex -> TvTone.Success to "已完成"
                        idx == activeIndex -> TvTone.Accent to "进行中"
                        else -> TvTone.Neutral to "等待中"
                    }
                    stageRow.addView(
                        LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            background = tvRoundedRect(
                                if (idx == activeIndex) TvUiPalette.accentBg else TvUiPalette.inset,
                                tvDpF(10f),
                                tvDp(1).coerceAtLeast(1),
                                if (idx == activeIndex) tvToneColors(TvTone.Accent).border else TvUiPalette.insetBorder,
                            )
                            setPadding(tvDp(12), tvDp(8), tvDp(12), tvDp(8))
                            addView(
                                TextView(this@TvSetupActivity).apply {
                                    text = formatSetupStageLabel(stage)
                                    textSize = 13.5f
                                    typeface = if (idx == activeIndex) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                                    setTextColor(if (idx == activeIndex) TvUiPalette.textPrimary else TvUiPalette.textSecondary)
                                },
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                            )
                            addView(tvStatusPill(this@TvSetupActivity, mark, tone, showDot = idx == activeIndex))
                        },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            if (idx > 0) topMargin = tvDp(6)
                        },
                    )
                }
                card.addView(stageRow)
            }
            is TvRimeSetupState.Failed -> {
                card.addView(
                    tvNoticeBanner(
                        this,
                        "错误代码：${state.error.code}\n阶段：${formatSetupStageLabel(state.error.stage)}",
                        TvTone.Error,
                        title = "词库暂不可用",
                        iconRes = R.drawable.ic_baseline_warning_24,
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = tvDp(12)
                        bottomMargin = tvDp(16)
                    },
                )
                card.addView(
                    tvActionButton(this, PRIMARY, "重试 TV 词库", R.drawable.ic_baseline_refresh_reversed_24, TvButtonStyle.Primary) {
                        rememberFocus(PRIMARY)
                        lifecycleScope.launch { RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Retry)) }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                focusIds += PRIMARY
                state.error.backupId?.let { backup ->
                    card.addView(
                        tvActionButton(this, 0x4d406, "恢复迁移前备份", R.drawable.ic_baseline_warning_24, TvButtonStyle.Destructive) {
                            rememberFocus(0x4d406)
                            lifecycleScope.launch { RimeDaemon.tvSetup.restoreBackup(backup) }
                        },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = tvDp(10)
                        },
                    )
                    focusIds += 0x4d406
                }
            }
            is TvRimeSetupState.RestoredBackup -> {
                card.addView(
                    tvNoticeBanner(
                        this,
                        "旧方案 ${state.schemaId} 已恢复，但 TV 词库尚未就绪。请显式重试 TV 词库以继续使用。",
                        TvTone.Warning,
                        title = "需要重新准备词库",
                        iconRes = R.drawable.ic_baseline_warning_24,
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = tvDp(12)
                        bottomMargin = tvDp(16)
                    },
                )
                card.addView(
                    tvActionButton(this, PRIMARY, "重试 TV 词库", R.drawable.ic_baseline_refresh_reversed_24, TvButtonStyle.Primary) {
                        rememberFocus(PRIMARY)
                        lifecycleScope.launch { RimeDaemon.tvSetup.ensureReady(SetupRequest(SetupReason.Retry)) }
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
                focusIds += PRIMARY
            }
            else -> {
                card.addView(
                    tvIndeterminateProgress(this),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tvDp(8)).apply {
                        topMargin = tvDp(16)
                    },
                )
            }
        }
    }

    private fun renderEnableStep(card: LinearLayout, facts: ImeSnapshot, focusIds: MutableList<Int>) {
        addHeroIntro(
            card,
            "步骤 2 / 4 · 系统启用",
            TvTone.Warning,
            "在系统设置中启用 Trime TV",
            "词库已就绪。请在系统输入法设置页面开启本输入法，返回后将自动按实际状态核实。",
        )
        card.addView(
            tvNoticeBanner(
                this,
                "1. 点击下方按钮打开系统输入法启用页\n2. 在列表中找到并开启「${getString(R.string.trime_app_name)}」\n3. 按遥控器返回键回到此页面自动核实",
                TvTone.Accent,
                title = "操作提示",
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = tvDp(14)
                bottomMargin = tvDp(18)
            },
        )
        val enablePageFailed = showSystemSettingsFallback || runCatching {
            recovery.capabilities(facts.device).any {
                it.capability == ImeCapability.EnablePage && it.status == CapabilityStatus.Failed
            }
        }.getOrDefault(false)
        card.addView(
            tvActionButton(this, PRIMARY, "打开系统输入法启用页", R.drawable.ic_baseline_settings_24, TvButtonStyle.Primary) {
                val result = recovery.openEnablePage()
                launchResult(TvSystemAction.EnablePage, result)
                if (result != SystemLaunch.Opened) {
                    showSystemSettingsFallback = true
                    rememberFocus(SYSTEM_SETTINGS)
                    refresh(preferredFocusId = SYSTEM_SETTINGS)
                } else {
                    rememberFocus(PRIMARY)
                    refresh()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        focusIds += PRIMARY
        if (enablePageFailed) {
            card.addView(
                tvActionButton(this, SYSTEM_SETTINGS, "打开电视通用设置", R.drawable.ic_baseline_settings_24, TvButtonStyle.Secondary) {
                    rememberFocus(SYSTEM_SETTINGS)
                    launchResult(TvSystemAction.SystemSettings, recovery.openSystemSettings())
                    refresh()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = tvDp(10)
                },
            )
            focusIds += SYSTEM_SETTINGS
        }
    }

    private fun renderSelectStep(card: LinearLayout, facts: ImeSnapshot, focusIds: MutableList<Int>) {
        addHeroIntro(
            card,
            "步骤 3 / 4 · 设为默认",
            TvTone.Warning,
            "切换为默认输入法",
            "已启用本输入法。切换前请先确认以下系统恢复路线，确保随时可以切回原输入法。",
        )
        card.addView(
            tvNoticeBanner(
                this,
                recoveryDescription(facts),
                TvTone.Warning,
                title = "恢复路线说明",
                iconRes = R.drawable.ic_baseline_warning_24,
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = tvDp(14)
                bottomMargin = tvDp(18)
            },
        )
        card.addView(
            tvActionButton(this, PRIMARY, "选择默认输入法", R.drawable.ic_baseline_keyboard_24, TvButtonStyle.Primary) {
                rememberFocus(PRIMARY)
                showTvDialog { onDismiss ->
                    TvDialogs.showConfirmDialog(
                        context = this,
                        title = "切换与恢复",
                        message = recoveryDescription(facts),
                        positiveText = "打开选择器",
                        negativeText = "返回",
                        onConfirm = {
                            launchResult(TvSystemAction.Picker, recovery.openPicker())
                            refresh()
                        },
                        onDismiss = onDismiss,
                    )
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        focusIds += PRIMARY
    }

    private fun renderTestStep(
        card: LinearLayout,
        oldEditor: EditText?,
        pairMode: Boolean,
        focusIds: MutableList<Int>,
    ) {
        addHeroIntro(
            card,
            if (pairMode) "手机扫码配对" else "步骤 4 / 4 · 输入测试",
            if (pairMode) TvTone.Accent else TvTone.Success,
            if (pairMode) "打开输入法并重新配对" else "词库、启用和默认状态已核实",
            if (pairMode) "确认下方测试框后会自动展示新的一次性局域网配对二维码。" else "确认下方标准测试框即可调起遥控器键盘，验证中文拼音输入与候选选词。",
        )
        val idleBorder = tvDpF(1.5f).roundToInt().coerceAtLeast(1)
        val focusBorder = tvDpF(2.5f).roundToInt().coerceAtLeast(2)
        val testEdit = oldEditor ?: EditText(this).apply {
            id = TEST_EDITOR
            hint = getString(R.string.tv_test_hint)
            setTextColor(TvUiPalette.textPrimary)
            setHintTextColor(TvUiPalette.textMuted)
            textSize = 20f
            inputType = InputType.TYPE_CLASS_TEXT
            isSaveEnabled = false
            setSingleLine(true)
            minimumHeight = tvDp(56)
            setPadding(tvDp(18), tvDp(12), tvDp(18), tvDp(12))
            if (pairMode) privateImeOptions = "tv_phone_pair"
            background = tvRoundedRect(TvUiPalette.inset, tvDpF(13f), idleBorder, TvUiPalette.rowBorder)
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) {
                    tvRoundedRect(TvUiPalette.inset, tvDpF(13f), focusBorder, TvUiPalette.accent)
                } else {
                    tvRoundedRect(TvUiPalette.inset, tvDpF(13f), idleBorder, TvUiPalette.rowBorder)
                }
            }
        }
        editor = testEdit
        card.addView(
            testEdit,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = tvDp(16)
                bottomMargin = tvDp(14)
            },
        )
        card.addView(
            tvActionButton(
                this,
                PRIMARY,
                if (pairMode) "打开输入法并重新配对" else "打开输入法测试",
                if (pairMode) R.drawable.ic_tv_qr_24 else R.drawable.ic_baseline_keyboard_24,
                TvButtonStyle.Primary,
            ) {
                rememberFocus(PRIMARY)
                editor?.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        card.addView(
            tvNoticeBanner(
                this,
                "方向键选字 · 确认键输入 · 左侧「扫码输入」可用手机浏览器直接发送文字",
                TvTone.Neutral,
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = tvDp(14)
            },
        )
        focusIds += PRIMARY
    }

    private fun addHeroIntro(
        card: LinearLayout,
        pillText: String,
        pillTone: TvTone,
        heading: String,
        detail: String,
    ) {
        card.addView(
            tvStatusPill(this, pillText, pillTone, showDot = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(12)
            },
        )
        card.addView(
            TextView(this).apply {
                text = heading
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(TvUiPalette.textPrimary)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = tvDp(6)
            },
        )
        card.addView(
            TextView(this).apply {
                text = detail
                textSize = 14f
                setTextColor(TvUiPalette.textSecondary)
                setLineSpacing(tvDpF(3f), 1.0f)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }

    private fun buildLiveFactsCard(
        state: TvRimeSetupState,
        sFacts: TvSetupFacts,
        facts: ImeSnapshot,
    ): LinearLayout {
        val card = tvSurfaceCard(this, paddingH = 16, paddingV = 14)
        card.addView(tvSectionHeader(this, "实时状态"))

        val (dictLabel, dictTone) = when {
            sFacts.setupReady -> "已就绪" to TvTone.Success
            state is TvRimeSetupState.Failed -> "准备失败" to TvTone.Error
            state is TvRimeSetupState.RestoredBackup -> "已恢复备份" to TvTone.Warning
            else -> "准备中" to TvTone.Accent
        }
        val rows = listOf(
            Triple("词库引擎", dictLabel, dictTone),
            Triple("系统启用", if (sFacts.enabled) "已启用" else "未启用", if (sFacts.enabled) TvTone.Success else TvTone.Warning),
            Triple(
                "当前默认",
                if (sFacts.selected) "Trime TV" else resolveImeLabel(facts.defaultId, facts),
                if (sFacts.selected) TvTone.Success else TvTone.Neutral,
            ),
        )
        rows.forEachIndexed { idx, (label, status, tone) ->
            card.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, tvDp(if (idx > 0) 9 else 0), 0, 0)
                    addView(
                        TextView(this@TvSetupActivity).apply {
                            text = label
                            textSize = 13f
                            setTextColor(TvUiPalette.textSecondary)
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    addView(tvStatusPill(this@TvSetupActivity, status, tone, showDot = true))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        return card
    }

    companion object {
        const val EXTRA_PAIR = "tv_pair_new_editor"
        private const val KEY_LAST_STEP = "last_step"
        private const val KEY_LAST_HAD_PRIMARY = "last_had_primary"
        private const val KEY_SYSTEM_SETTINGS_FALLBACK = "system_settings_fallback"
    }
}
