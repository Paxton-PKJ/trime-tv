// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ui.main.MainActivity
import com.osfans.trime.ui.tv.system.AndroidTvImeSystemGateway

fun Context.isTelevision() = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
    packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

class TvEntryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isTelevision()) com.osfans.trime.ime.core.TrimeInputMethodService.endActiveTvInputForSettings()
        val target = if (!isTelevision()) MainActivity::class.java else {
            val facts = setupFacts(RimeDaemon.tvSetup.state.value, AndroidTvImeSystemGateway(this).snapshot())
            if (setupStep(facts) == TvSetupStep.Test) TvSettingsActivity::class.java else TvSetupActivity::class.java
        }
        val forwardIntent = Intent(this, target).apply {
            intent?.action?.takeIf { it != Intent.ACTION_MAIN }?.let { action = it }
            intent?.extras?.let(::putExtras)
        }
        startActivity(forwardIntent)
        finish()
    }
}
