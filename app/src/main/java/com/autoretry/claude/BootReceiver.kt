package com.autoretry.claude

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val savedTime = AlarmScheduler.getScheduledTime(context)
            if (savedTime > System.currentTimeMillis()) {
                AlarmScheduler.scheduleAt(context, savedTime)
            }
        }
    }
}
