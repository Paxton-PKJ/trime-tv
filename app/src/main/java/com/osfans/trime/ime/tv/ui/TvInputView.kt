// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.tv.ui

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.tv.TvRimeAdapter
import com.osfans.trime.ime.tv.candidates.CandidateMove
import com.osfans.trime.ime.tv.candidates.CandidateVersion
import com.osfans.trime.ime.tv.candidates.TvCandidateController
import com.osfans.trime.ime.tv.focus.TvDirection
import com.osfans.trime.ime.tv.focus.TvFocus
import com.osfans.trime.ime.tv.focus.TvFocusModel
import com.osfans.trime.ime.tv.focus.TvKey
import com.osfans.trime.ime.tv.focus.TvKeyRouter
import com.osfans.trime.ime.tv.focus.TvRemoteKey
import com.osfans.trime.ime.tv.focus.TvZone
import com.osfans.trime.ime.tv.session.EditorPolicy
import com.osfans.trime.util.AppUtils
import com.osfans.trime.ui.tv.PersistentTvPreferences
import com.osfans.trime.ui.tv.TvSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** TV-only IME surface. It owns visual focus without taking focus from the editor. */
class TvInputView(private val service: TrimeInputMethodService, private val router: TvKeyRouter) : FrameLayout(service) {
    private val adapter = TvRimeAdapter(service)
    private val model = TvFocusModel()
    private var symbols = false
    private var prompt = false
    private var promptIndex = 0
    @Volatile private var layoutRevision = 0L
    private var candidateCollector: Job? = null
    private var preferencesCollector: Job? = null
    private var settings = PersistentTvPreferences.get(service).settings.value
    private var ascii = false
    private var caps = false
    private var preedit = ""
    private var preeditCursorPos = 0
    private var hasEngineCandidates = false
    private var info: EditorInfo? = null
    private val actionKeys = mutableListOf<TvKeyView>()
    private val promptKeys = mutableListOf<TvKeyView>()
    private val heading = TextView(context).apply {
        textSize = 20f
        setTextColor(TvPalette.muted)
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val keyboard = TvKeyboardView(context, ::activate)
    private val candidates = TvCandidateView(context, ::activate)
    private fun candidateVersion() = CandidateVersion(service.tvEditorRevision, service.tvCompositionRevision, layoutRevision)
    val candidateController = TvCandidateController(adapter, service.lifecycleScope, ::candidateVersion)
    /** Task 5 preferences use this seam; the measured layout and request version update together. */
    fun setCandidateTextSizeSp(size: Float) { candidates.candidateTextSizeSp = size }
    /** Function labels are words, not letters; a slightly smaller size keeps every label whole. */
    private fun functionSp() = settings.font.keySp - 2f
    private fun applySettings(value: TvSettings) {
        val geometryChanged = settings.heightPercent != value.heightPercent || settings.font != value.font
        val layoutChanged = settings.layout != value.layout
        settings = value
        keyboard.keyTextSizeSp = value.font.keySp.toFloat()
        actionKeys.forEach { it.textSize = functionSp() }
        if (layoutChanged) rebuildKeyboard()
        setCandidateTextSizeSp(value.font.candidateSp.toFloat())
        if (geometryChanged) candidates.refreshTextMetrics()
        refreshPhoneInput()
    }
    fun invalidateCandidates() { candidateController.invalidate(candidateVersion()) }
    private val leftFlank = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val rightFlank = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val mainBody = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val choices = LinearLayout(context).apply { visibility = GONE }
    private val phone = PhoneInputPanel(context) { service.togglePhoneInput() }
    val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(TvPalette.panel)
        setPadding(dp(14), dp(6), dp(14), dp(6))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    init {
        adapter.candidateRequestIsCurrent = candidateController::isCurrent
        adapter.measureCandidate = candidates::measureCandidate
        candidates.onGeometryChanged = { available, padding, gap ->
            layoutRevision++
            candidateController.updateLayout(available, padding, gap, layoutRevision)
            if (service.tvRimeReady && hasEngineCandidates && candidateController.state.value.line == null) candidateController.refresh()
        }
        mainBody.addView(leftFlank, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 2f))
        mainBody.addView(keyboard, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 10f))
        mainBody.addView(rightFlank, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 2f))
        panel.addView(heading, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))
        panel.addView(candidates, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        panel.addView(mainBody, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 4f))
        panel.addView(choices, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        panel.addView(phone, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.40).toInt(), Gravity.BOTTOM))
        rebuildKeyboard()
        refreshPhoneInput()
        updateHeading()
        applySettings(settings)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        preferencesCollector = service.lifecycleScope.launch {
            PersistentTvPreferences.get(service).settings.collect(::applySettings)
        }
        candidateCollector = service.lifecycleScope.launch {
            candidateController.state.collect { state ->
                model.updateCandidates(state.line?.cells?.map { it.candidate.globalIndex }.orEmpty(), state.selectedGlobalIndex)
                candidates.render(state)
                highlight()
                updateHeading()
            }
        }
    }

    override fun onDetachedFromWindow() {
        candidateCollector?.cancel()
        candidateCollector = null
        preferencesCollector?.cancel()
        preferencesCollector = null
        invalidateCandidates()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        candidates.refreshTextMetrics()
        applySettings(settings)
    }

    fun startInput(editor: EditorInfo) {
        router.suspendPresses()
        info = editor
        symbols = editor.inputType and android.text.InputType.TYPE_MASK_CLASS in setOf(
            android.text.InputType.TYPE_CLASS_NUMBER, android.text.InputType.TYPE_CLASS_PHONE, android.text.InputType.TYPE_CLASS_DATETIME,
        )
        prompt = false
        caps = false
        invalidateCandidates()
        preedit = ""
        preeditCursorPos = 0
        hasEngineCandidates = false
        model.updateCandidates(emptyList())
        candidates.render(candidateController.state.value)
        rebuildKeyboard()
        model.select(TvFocus(TvZone.KEYS, if (symbols) model.rows[0][0].id else model.rows[1][0].id))
        refreshPhoneInput()
        highlight()
    }

    fun finishInput() {
        router.suspendPresses()
        prompt = false
        caps = false
        invalidateCandidates()
    }

    private fun createActionKey(key: TvKey): TvKeyView {
        val label = when (key.id) {
            "language" -> if (ascii) "英文" else "中文"
            "symbols" -> if (symbols) "ABC/拼音" else key.label
            "editor" -> TvRimeAdapter.actionLabel(info)
            else -> key.label
        }
        val role = if (key.id == "editor") TvKeyRole.Primary else TvKeyRole.Function
        return TvKeyView(context, TvFocus(TvZone.ACTIONS, key.id), label, functionSp(), role).apply {
            setOnClickListener { activate(focusId) }
            actionKeys.add(this)
        }
    }

    private fun renderFlank(container: LinearLayout, flankRows: List<List<TvKey>>) {
        flankRows.forEach { row ->
            val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { key ->
                strip.addView(
                    createActionKey(key),
                    LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(dp(3), dp(3), dp(3), dp(3))
                    },
                )
            }
            container.addView(strip, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun rebuildKeyboard() {
        model.configure(
            symbols,
            EditorPolicy.allowsRemote(info),
            settings.layout,
            capsEnabled = ascii && !symbols,
            capsActive = caps,
        )
        keyboard.render(model.rows, model.columns, capsActive = caps)
        leftFlank.removeAllViews()
        rightFlank.removeAllViews()
        actionKeys.clear()
        renderFlank(leftFlank, model.leftFlank)
        renderFlank(rightFlank, model.rightFlank)
        highlight()
    }

    private fun changeSymbolsMode(enabled: Boolean) {
        service.invalidateTvCandidates()
        symbols = enabled
        rebuildKeyboard()
        if (service.tvRimeReady && hasEngineCandidates) candidateController.refresh()
    }

    fun refreshPhoneInput() {
        val active = service.phoneInputState != null
        panel.layoutParams = (panel.layoutParams as LayoutParams).apply {
            // Retain text and focus insets when accessibility font scaling needs extra space.
            val row = android.text.TextPaint().apply { textSize = settings.font.candidateSp * resources.displayMetrics.scaledDensity }.fontMetricsInt.let { it.bottom - it.top } + dp(8)
            val normal = maxOf((resources.displayMetrics.heightPixels * settings.heightPercent / 100f).toInt(), dp(46) + row * 5)
            height = if (active) maxOf(normal, dp(310)) else normal
        }
        phone.render(service.phoneInputState, EditorPolicy.allowsRemote(info))
        phone.visibility = if (active) VISIBLE else GONE
        mainBody.visibility = if (active || prompt) GONE else VISIBLE
        candidates.visibility = if (active || prompt) GONE else VISIBLE
        choices.visibility = if (prompt && !active) VISIBLE else GONE
        updateHeading()
    }

    fun showPhoneCompositionChoice() {
        prompt = true
        promptIndex = 0
        choices.removeAllViews()
        promptKeys.clear()
        listOf("提交当前候选", "取消拼音", "继续本地输入").forEachIndexed { index, label ->
            val view = TvKeyView(context, TvFocus(TvZone.ACTIONS, "choice:$index"), label, functionSp(), TvKeyRole.Function)
            view.setOnClickListener { promptIndex = index; choosePhoneOption() }
            promptKeys.add(view)
            choices.addView(view, LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(5, 5, 5, 5) })
        }
        refreshPhoneInput()
        highlight()
    }

    private fun choosePhoneOption() {
        val choice = promptIndex
        prompt = false
        refreshPhoneInput()
        if (choice < 2) service.resolveTvPhoneComposition(commit = choice == 0)
    }

    fun handleRimeMessage(message: RimeMessage<*>) {
        if (!service.tvRimeReady) { updateHeading(); return }
        when (message) {
            is RimeMessage.CompositionMessage -> {
                val next = message.data.preedit.orEmpty()
                val nextCursor = codePointsToUtf8Bytes(next, message.data.cursorPos)
                if (next != preedit || nextCursor != preeditCursorPos) service.invalidateTvCandidates()
                preedit = next
                preeditCursorPos = nextCursor
            }
            is RimeMessage.SchemaMessage -> {
                service.invalidateTvCandidates()
                if (hasEngineCandidates) candidateController.refresh()
            }
            is RimeMessage.CommitTextMessage -> if (!message.data.text.isNullOrEmpty()) service.invalidateTvCandidates()
            is RimeMessage.OptionMessage -> {
                if (message.data.option == "ascii_mode" && ascii != message.data.value) {
                    service.invalidateTvCandidates()
                    ascii = message.data.value
                    if (!ascii) caps = false
                    rebuildKeyboard()
                    if (hasEngineCandidates) candidateController.refresh()
                }
            }
            is RimeMessage.StatusMessage -> {
                if (ascii != message.data.isAsciiMode) {
                    service.invalidateTvCandidates()
                    ascii = message.data.isAsciiMode
                    if (!ascii) caps = false
                    rebuildKeyboard()
                    if (hasEngineCandidates) candidateController.refresh()
                }
            }
            is RimeMessage.BulkCandidatesMessage -> {
                hasEngineCandidates = message.data.candidates.isNotEmpty()
                if (hasEngineCandidates) candidateController.refresh() else invalidateCandidates()
            }
            else -> Unit
        }
        updateHeading()
    }

    private fun updateHeading() {
        heading.text = when {
            !service.tvRimeReady -> when (service.tvSetupState.value) {
                is com.osfans.trime.ime.tv.setup.TvRimeSetupState.Failed -> "词库准备失败 · 打开设置重试、诊断或恢复"
                is com.osfans.trime.ime.tv.setup.TvRimeSetupState.RestoredBackup -> "已恢复旧备份 · 打开设置重试 TV 词库或恢复系统输入法"
                else -> "词库正在准备 · 设置与恢复仍可使用"
            }
            service.phoneInputState != null -> "手机输入 · 按返回或确认结束连接"
            prompt -> "当前拼音：$preedit   ·   切换前请选择"
            candidateController.state.value.error != null -> "候选加载失败 · 按左右重试"
            preedit.isNotEmpty() -> "拼音：${formatPreeditWithCursor(preedit, preeditCursorPos)}   ·   按上选择候选，返回取消拼音"
            else -> "方向移动，确认输入，返回收起"
        }
        // Only the pinyin being typed is content; the other lines are hints.
        heading.setTextColor(if (service.tvRimeReady && !prompt && preedit.isNotEmpty()) TvPalette.text else TvPalette.muted)
    }

    private fun highlight() {
        keyboard.highlight(model.focus, model.verticalPreviewKeys())
        candidates.highlight(model.focus)
        actionKeys.forEach { it.highlight(it.focusId == model.focus) }
        promptKeys.forEachIndexed { index, key -> key.highlight(index == promptIndex) }
    }

    private fun activate(focus: TvFocus) {
        if (focus.zone == TvZone.ACTIONS && focus.itemId == "settings") {
            service.endTvInputForSettings()
            AppUtils.launchMainActivity(service)
            return
        }
        if (!service.tvRimeReady || !service.isInputViewShown || service.phoneInputState != null) return
        if (settings.sound) playSoundEffect(android.view.SoundEffectConstants.CLICK)
        if (focus != model.focus) model.select(focus)
        when (focus.zone) {
            TvZone.KEYS -> {
                if (focus.itemId == "caps") {
                    caps = !caps
                    rebuildKeyboard()
                } else {
                    val text = model.rows.flatten().first { it.id == focus.itemId }.text!!
                    when {
                        symbols || (text.length == 1 && text[0] in '0'..'9') -> adapter.insertLiteral(text)
                        ascii -> adapter.insertLiteral(if (caps) text.uppercase() else text)
                        else -> adapter.typeAscii(text[0].code)
                    }
                }
            }
            TvZone.CANDIDATES -> {
                candidateController.selectGlobalIndex(focus.itemId.substringAfter(':').toInt())
                candidateController.setCandidateFocus(true)
                candidateController.confirm()
                model.restoreKey()
                candidateController.setCandidateFocus(false)
            }
            TvZone.ACTIONS -> when (focus.itemId) {
                "language" -> adapter.toggleLanguage()
                "symbols" -> changeSymbolsMode(!symbols)
                "backspace" -> adapter.backspace()
                "space" -> adapter.typeAscii(' '.code)
                "editor" -> adapter.editorAction()
                "cursor_left" -> adapter.moveCursor(false)
                "cursor_right" -> adapter.moveCursor(true)
                "phone" -> service.prepareTvPhoneInput()
                "settings" -> {
                    service.endTvInputForSettings()
                    AppUtils.launchMainActivity(service)
                }
            }
        }
        highlight()
    }

    fun onRemoteKey(key: TvRemoteKey, event: KeyEvent): Boolean {
        val result = if (event.action == KeyEvent.ACTION_UP) router.up(key) else router.down(
            key, event.eventTime, event.repeatCount, service.isInputViewShown,
            repeatActivation = !prompt && service.phoneInputState == null &&
                model.focus.zone == TvZone.ACTIONS && model.focus.itemId in setOf("backspace", "cursor_left", "cursor_right"),
        )
        if (!result.activate || event.isCanceled) return result.consumed
        if (service.phoneInputState != null) {
            if (key == TvRemoteKey.BACK || key == TvRemoteKey.CONFIRM) service.togglePhoneInput()
            return true
        }
        if (prompt) {
            when (key) {
                TvRemoteKey.BACK -> { prompt = false; refreshPhoneInput() }
                TvRemoteKey.LEFT -> promptIndex = (promptIndex + 2) % 3
                TvRemoteKey.RIGHT -> promptIndex = (promptIndex + 1) % 3
                TvRemoteKey.CONFIRM -> choosePhoneOption()
                else -> Unit
            }
            highlight()
            return true
        }
        if (service.tvRimeReady && candidateController.state.value.error != null && candidateController.state.value.line == null &&
            key in setOf(TvRemoteKey.LEFT, TvRemoteKey.RIGHT)
        ) candidateController.refresh()
        if (service.tvRimeReady && model.focus.zone == TvZone.CANDIDATES && key in setOf(TvRemoteKey.LEFT, TvRemoteKey.RIGHT, TvRemoteKey.DOWN)) {
            candidateController.move(when (key) {
                TvRemoteKey.LEFT -> CandidateMove.Left
                TvRemoteKey.RIGHT -> CandidateMove.Right
                else -> CandidateMove.Down
            })
            if (key == TvRemoteKey.DOWN) model.restoreKey()
            highlight()
            return true
        }
        when (key) {
            TvRemoteKey.LEFT -> model.move(TvDirection.LEFT)
            TvRemoteKey.RIGHT -> model.move(TvDirection.RIGHT)
            TvRemoteKey.UP -> model.move(TvDirection.UP)
            TvRemoteKey.DOWN -> model.move(TvDirection.DOWN)
            TvRemoteKey.CONFIRM -> activate(model.focus)
            TvRemoteKey.DELETE -> if (service.tvRimeReady) adapter.backspace()
            TvRemoteKey.BACK -> {
                if (symbols) changeSymbolsMode(false)
                else service.handleTvBack()
            }
        }
        candidateController.setCandidateFocus(model.focus.zone == TvZone.CANDIDATES)
        if (model.focus.zone == TvZone.CANDIDATES) candidateController.selectGlobalIndex(model.focus.itemId.substringAfter(':').toInt())
        highlight()
        return true
    }

    companion object {
        internal fun codePointsToUtf8Bytes(text: String, cursorCodePoints: Int): Int {
            if (cursorCodePoints <= 0 || text.isEmpty()) return 0
            var bytes = 0
            var codePoints = 0
            var index = 0
            while (index < text.length && codePoints < cursorCodePoints) {
                val codePoint = text.codePointAt(index)
                bytes += when {
                    codePoint <= 0x7F -> 1
                    codePoint <= 0x7FF -> 2
                    codePoint <= 0xFFFF -> 3
                    else -> 4
                }
                codePoints++
                index += Character.charCount(codePoint)
            }
            return bytes
        }

        fun formatPreeditWithCursor(preedit: String, cursorUtf8Bytes: Int): String {
            if (preedit.isEmpty()) return ""
            val clean = StringBuilder(preedit.length)
            var rawBytes = 0
            var cleanCursorIndex = 0
            var placed = false
            var index = 0
            while (index < preedit.length) {
                val codePoint = preedit.codePointAt(index)
                val charCount = Character.charCount(codePoint)
                val cpBytes = when {
                    codePoint <= 0x7F -> 1
                    codePoint <= 0x7FF -> 2
                    codePoint <= 0xFFFF -> 3
                    else -> 4
                }
                if (codePoint == 0x2038) {
                    if (!placed && rawBytes >= cursorUtf8Bytes) {
                        cleanCursorIndex = clean.length
                        placed = true
                    }
                    rawBytes += cpBytes
                    index += charCount
                    continue
                }
                if (!placed && rawBytes + cpBytes > cursorUtf8Bytes) {
                    cleanCursorIndex = clean.length
                    placed = true
                }
                clean.appendCodePoint(codePoint)
                rawBytes += cpBytes
                index += charCount
            }
            if (!placed) cleanCursorIndex = clean.length
            return clean.substring(0, cleanCursorIndex) + "▏" + clean.substring(cleanCursorIndex)
        }

        fun remoteKey(code: Int): TvRemoteKey? = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> TvRemoteKey.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> TvRemoteKey.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> TvRemoteKey.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> TvRemoteKey.DOWN
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TvRemoteKey.CONFIRM
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> TvRemoteKey.BACK
            KeyEvent.KEYCODE_DEL -> TvRemoteKey.DELETE
            else -> null
        }
    }
}
