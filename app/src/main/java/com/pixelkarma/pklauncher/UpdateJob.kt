package com.pixelkarma.pklauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal class UpdateJob : JobService() {
    private var check: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!enabled(this)) return false
        check = CoroutineScope(Dispatchers.Main).launch {
            val retry = try {
                notifyUpdates(CatalogRepository(applicationContext).refresh())
                false
            } catch (_: Exception) {
                ensureActive()
                true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        check?.cancel()
        return true
    }

    private fun notifyUpdates(entries: List<AppEntry>) {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val prefs = getSharedPreferences("updates", MODE_PRIVATE)
        val updates = entries.filter {
            it.hasUpdate && it.issue == null &&
                prefs.getLong(it.app.packageId, 0) < (it.release?.versionCode ?: 0)
        }
        if (updates.isEmpty()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (manager.getNotificationChannel(CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return
        val launch = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val names = updates.joinToString { it.app.name }
        manager.notify(JOB_ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (updates.size == 1) "App update available" else "App updates available")
            .setContentText(names)
            .setStyle(Notification.BigTextStyle().bigText(names))
            .setAutoCancel(true)
            .setContentIntent(launch)
            .build())
        prefs.edit {
            updates.forEach { putLong(it.app.packageId, checkNotNull(it.release).versionCode) }
        }
    }

    companion object {
        private const val JOB_ID = 710
        private const val CHANNEL = "updates"

        fun enabled(context: Context): Boolean =
            context.getSharedPreferences("updates", MODE_PRIVATE).getBoolean("enabled", false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("updates", MODE_PRIVATE).edit { putBoolean("enabled", enabled) }
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!enabled) {
                scheduler.cancel(JOB_ID)
            } else if (scheduler.getPendingJob(JOB_ID) == null) {
                scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .setPeriodic(12 * 60 * 60 * 1000L)
                    .build())
            }
        }
    }
}
