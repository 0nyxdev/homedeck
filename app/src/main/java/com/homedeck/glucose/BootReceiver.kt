package com.homedeck.glucose

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.homedeck.MainActivity

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> GlucosePollService.start(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                GlucosePollService.start(context)
                // While HomeDeck is being replaced Android can ask which home app to use, and nobody may be there to answer.
                if (context.getSystemService(DevicePolicyManager::class.java)?.isDeviceOwnerApp(context.packageName) == true) {
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }
}
