package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.core.utils.EmailPollingWorker
import java.util.concurrent.TimeUnit

class MailApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Log.i("MailApplication", "Application onCreate: Initializing notification channels and low-egress WorkManager...")

        createNotificationChannel()
        scheduleBackgroundPolling()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "New Email Alerts"
            val descriptionText = "Notifies you when secure temporary emails arrive."
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(EmailPollingWorker.CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
            }
            val notificationManager: NotificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun scheduleBackgroundPolling() {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            // Run at most once per hour in background instead of 5-second foreground polling
            val workRequest = PeriodicWorkRequestBuilder<EmailPollingWorker>(60, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .addTag(EmailPollingWorker.WORK_TAG)
                .build()

            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                EmailPollingWorker.WORK_TAG,
                ExistingPeriodicWorkPolicy.UPDATE,
                workRequest
            )
            Log.i("MailApplication", "Low-egress hourly email polling work scheduled.")
        } catch (e: Exception) {
            Log.e("MailApplication", "Failed to schedule periodic polling: ${e.localizedMessage}")
        }
    }
}
