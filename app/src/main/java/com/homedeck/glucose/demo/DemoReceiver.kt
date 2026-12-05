package com.homedeck.glucose.demo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only control for demo mode from adb. Ignored unless the app is debuggable.
 * Declare it in src/debug/AndroidManifest.xml so release builds do not contain it.
 * Extra "scenario": NORMAL, LOW, URGENT_LOW, HIGH, STALE, or OFF to leave demo mode.
 */
class DemoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val name = intent.getStringExtra(EXTRA_SCENARIO)?.trim()?.uppercase() ?: return
        val scenario = DemoScenario.entries.firstOrNull { it.name == name }
        if (scenario == null && name != "OFF") return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (scenario != null) enableDemo(app, scenario) else disableDemo(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.homedeck.DEMO"
        const val EXTRA_SCENARIO = "scenario"
    }
}
