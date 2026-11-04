package com.osfans.trime.ui.tv

import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ime.tv.setup.SetupFailure
import com.osfans.trime.ime.tv.setup.SetupStage
import com.osfans.trime.ui.tv.system.*
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TvSetupFlowTest : StringSpec({
    "facts advance in order and cancelled system requests do not advance" {
        setupStep(TvSetupFacts(false, true, true)) shouldBe TvSetupStep.Prepare
        setupStep(TvSetupFacts(true, false, true)) shouldBe TvSetupStep.Enable
        val unchanged = TvSetupFacts(true, true, false)
        repeat(2) { setupStep(unchanged) shouldBe TvSetupStep.Select }
        setupStep(TvSetupFacts(true, true, true)) shouldBe TvSetupStep.Test
    }
    "restored backup never opens input" {
        isTvSetupReady(TvRimeSetupState.RestoredBackup("old", "backup")) shouldBe false
        isTvSetupReady(TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")) shouldBe true
        isTvSetupReady(TvRimeSetupState.Ready("other", "2026-10-27")) shouldBe false
        isTvSetupReady(TvRimeSetupState.Ready("tv_pinyin", "stale")) shouldBe false
    }
    "unknown self and stale default do not bypass enable facts" {
        val ready = TvRimeSetupState.Ready("tv_pinyin", "2026-10-27")
        val disabled = ImeTarget("self", "TV", "app", false, false)
        val snapshot = ImeSnapshot("self", "self", listOf(disabled), DeviceIdentity(29, "brand", "model"), 1)
        setupStep(setupFacts(ready, snapshot)) shouldBe TvSetupStep.Enable
        setupStep(setupFacts(ready, snapshot.copy(selfId = ""))) shouldBe TvSetupStep.Enable
    }
    "working and deployment failure retain preparation even if Android enabled and selected" {
        val snapshot = ImeSnapshot("self", "self", listOf(ImeTarget("self", "TV", "app", false, true)), DeviceIdentity(29, "brand", "model"), 1)
        val states = listOf(TvRimeSetupState.Working(SetupStage.Deploying), TvRimeSetupState.Failed(SetupFailure(SetupStage.Deploying, "FAILED", true, "backup")), TvRimeSetupState.RestoredBackup("old", "backup"))
        states.forEach { setupStep(setupFacts(it, snapshot)) shouldBe TvSetupStep.Prepare }
    }
})
