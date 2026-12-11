package com.homedeck.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.homedeck.HomeDeckApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Pairing sent by the companion over adb, so nobody has to paste the long code on the Show.
 * The manifest only accepts senders holding DUMP (adb shell and the system), never other apps.
 * Result codes: 1 saved, 2 not a valid code.
 */
class PcPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra("code")?.trim()
        if (code == null || PcPairing.parse(code) == null) {
            resultCode = 2
            return
        }
        val app = context.applicationContext as HomeDeckApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.settingsRepo.setPcPairing(code)
                pending.resultCode = 1
            } finally {
                pending.finish()
            }
        }
    }
}
