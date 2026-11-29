package com.greenify.reborn.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.greenify.reborn.data.AppPreferences

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val appCtx = context.applicationContext
            val prefs = AppPreferences(appCtx).state.value
            AutoHibernationScheduler.syncPeriodicSchedule(
                context = appCtx,
                enabled = prefs.autoHibernationEnabled,
                intervalMinutes = prefs.autoHibernationIntervalMinutes,
            )
            RecentsSwipeMonitorService.sync(
                context = appCtx,
                settings = prefs,
            )
            if (action == Intent.ACTION_BOOT_COMPLETED) {
                AutoHibernationScheduler.enqueueBootApply(appCtx)
            }
        }
    }
}
