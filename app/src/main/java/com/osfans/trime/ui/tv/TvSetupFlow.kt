// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import com.osfans.trime.ime.tv.setup.TvRimeSetupState
import com.osfans.trime.ime.tv.setup.TvRimeSetupCoordinator
import com.osfans.trime.ui.tv.system.ImeSnapshot

data class TvSetupFacts(val setupReady: Boolean, val enabled: Boolean, val selected: Boolean)
enum class TvSetupStep { Prepare, Enable, Select, Test }
fun isTvSetupReady(state: TvRimeSetupState) = state is TvRimeSetupState.Ready &&
    state.schemaId == TvRimeSetupCoordinator.SCHEMA_ID && state.dictionaryVersion == TvRimeSetupCoordinator.DICTIONARY_VERSION
fun setupFacts(state: TvRimeSetupState, snapshot: ImeSnapshot) = TvSetupFacts(
    isTvSetupReady(state), snapshot.selfId.isNotBlank() && snapshot.installed.any { it.id == snapshot.selfId && it.enabled },
    snapshot.selfId.isNotBlank() && snapshot.defaultId == snapshot.selfId,
)
fun setupStep(facts: TvSetupFacts) = when {
    !facts.setupReady -> TvSetupStep.Prepare
    !facts.enabled -> TvSetupStep.Enable
    !facts.selected -> TvSetupStep.Select
    else -> TvSetupStep.Test
}
