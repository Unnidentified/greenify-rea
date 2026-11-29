package com.greenify.reborn.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.greenify.reborn.MainActivity
import com.greenify.reborn.R
import com.greenify.reborn.data.AppLogStore
import com.greenify.reborn.data.AppPreferences
import com.greenify.reborn.data.DeviceAppRepository
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.ResolvedBackend
import java.util.concurrent.TimeUnit

class HibernationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val preferences = AppPreferences(applicationContext)
        val settings = preferences.state.value
        val logStore = AppLogStore.getInstance(applicationContext)

        if (settings.autoHibernationScreenOffOnly) {
            val powerManager = applicationContext.getSystemService(PowerManager::class.java)
            if (powerManager?.isInteractive == true) {
                logStore.info("SCHEDULER", "Skipped scheduled nap: screen is currently interactive.")
                return Result.success()
            }
        }

        val repository = DeviceAppRepository(applicationContext)
        val engine = HibernationEngine(applicationContext, preferences, repository)
        val runtimeSignals = engine.queryLiveRuntimeSignals()
        val snapshot = repository.loadInstalledApps(
            perAppPolicies = settings.perAppPolicies,
            lastNappedTimestamps = settings.lastNappedTimestamps,
            wakeupRecords = settings.wakeupRecords,
            includeSystemApps = settings.includeSystemApps,
            wakeupTrackerEnabled = settings.wakeupTrackerEnabled,
            runtimeSignals = runtimeSignals,
        )
        preferences.updateWakeupRecords(snapshot.updatedWakeupRecords)

        val targetApps = snapshot.apps.filter { app ->
            if (app.policy.strategy == HibernationStrategy.EXEMPT) return@filter false
            if (settings.ignoreBackgroundFree && app.isStopped) return@filter false
            if (settings.autoHibernateAllUserApps) {
                !app.isSystemApp || app.policy.includeInScheduledNaps
            } else {
                app.policy.includeInScheduledNaps
            }
        }

        val packages = targetApps.map { it.packageName }
        if (packages.isEmpty()) {
            logStore.info("SCHEDULER", "Scheduled nap run had 0 eligible packages.")
            return Result.success()
        }

        val batchResult = engine.hibernate(packages, preloadedSignals = runtimeSignals)
        if (settings.quickActionNotificationEnabled && batchResult.succeeded.isNotEmpty()) {
            postSummaryNotification(applicationContext, batchResult.message)
        }
        return if (batchResult.failed.isEmpty() || batchResult.succeeded.isNotEmpty()) {
            Result.success()
        } else {
            Result.retry()
        }
    }

    private fun postSummaryNotification(context: Context, summaryText: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channelId = context.getString(R.string.channel_hibernation_id)
        val channel = NotificationChannel(
            channelId,
            context.getString(R.string.channel_hibernation_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.channel_hibernation_desc)
        }
        manager.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hibernateNowIntent = PendingIntent.getBroadcast(
            context,
            1,
            Intent(AutomationReceiver.ACTION_HIBERNATE_NOW).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_tile_leaf)
            .setContentTitle("Greenify Scheduled Nap")
            .setContentText(summaryText)
            .setContentIntent(openIntent)
            .addAction(0, "Hibernate Now", hibernateNowIntent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(SUMMARY_NOTIFICATION_ID, notif) }
    }

    companion object {
        private const val SUMMARY_NOTIFICATION_ID = 4103
    }
}

/**
 * Runs ~15 seconds after device boot to apply configured device presets, standby bucket overrides,
 * hardened nap restrictions, and scheduled/configured app hibernation.
 */
class BootApplyWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val preferences = AppPreferences(applicationContext)
        val settings = preferences.state.value
        val logStore = AppLogStore.getInstance(applicationContext)
        val repository = DeviceAppRepository(applicationContext)
        val engine = HibernationEngine(applicationContext, preferences, repository)

        val env = repository.inspectEnvironment(
            preferredMode = settings.workingMode,
            probeRoot = settings.workingMode == com.greenify.reborn.model.WorkingMode.ROOT || settings.rootVerifiedPreviously,
            previousRootVerified = settings.rootVerifiedPreviously,
        )
        if (env.resolvedBackend == ResolvedBackend.NON_ROOT) {
            return if (runAttemptCount < 3) {
                logStore.warn("BOOT_APPLY", "Privileged backend not ready yet after boot; retrying (${runAttemptCount + 1}/3).")
                Result.retry()
            } else {
                logStore.warn("BOOT_APPLY", "Skipped post-boot apply: no Shizuku or Root access available.")
                Result.success()
            }
        }

        var presetActions = 0
        if (settings.playStoreFreezePreset) {
            engine.applyPlayStorePreset(freeze = true)
            presetActions++
        }
        if (settings.onePlusCameraPreset) {
            engine.applyOnePlusCameraPreset(enable = true)
            presetActions++
        }

        val runtimeSignals = engine.queryLiveRuntimeSignals(env.resolvedBackend)
        val snapshot = repository.loadInstalledApps(
            perAppPolicies = settings.perAppPolicies,
            lastNappedTimestamps = settings.lastNappedTimestamps,
            wakeupRecords = settings.wakeupRecords,
            includeSystemApps = settings.includeSystemApps,
            wakeupTrackerEnabled = settings.wakeupTrackerEnabled,
            runtimeSignals = runtimeSignals,
        )

        val targets = snapshot.apps.filter { app ->
            val p = app.policy
            if (p.strategy == HibernationStrategy.EXEMPT) return@filter false
            val hasAppRule = !p.isDefault
            val inUserAuto = settings.autoHibernateAllUserApps && !app.isSystemApp
            hasAppRule || inUserAuto
        }.map { it.packageName }

        if (targets.isNotEmpty()) {
            val result = engine.hibernate(targets, preloadedSignals = runtimeSignals)
            logStore.exec(
                tag = "BOOT_APPLY",
                message = "Post-boot configured rules applied: ${result.succeeded.size} app(s), $presetActions preset(s).",
                detail = result.message,
            )
        } else if (presetActions > 0) {
            logStore.exec(
                tag = "BOOT_APPLY",
                message = "Post-boot applied $presetActions configured device preset(s).",
            )
        }
        return Result.success()
    }
}

object AutoHibernationScheduler {

    private const val PERIODIC_WORK_NAME = "greenify_reborn_auto_hibernation"
    private const val ONE_TIME_WORK_NAME = "greenify_reborn_manual_hibernation"
    private const val BOOT_APPLY_WORK_NAME = "greenify_reborn_boot_apply"
    const val BOOT_APPLY_DELAY_SECONDS = 15L

    fun enqueueBootApply(context: Context, delaySeconds: Long = BOOT_APPLY_DELAY_SECONDS) {
        val request = OneTimeWorkRequestBuilder<BootApplyWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            BOOT_APPLY_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun enqueueImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<HibernationWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun syncPeriodicSchedule(context: Context, enabled: Boolean, intervalMinutes: Int) {
        val workManager = WorkManager.getInstance(context)
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val clampedMinutes = intervalMinutes.coerceAtLeast(15).toLong()
        val request = PeriodicWorkRequestBuilder<HibernationWorker>(
            clampedMinutes,
            TimeUnit.MINUTES,
        ).build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}
