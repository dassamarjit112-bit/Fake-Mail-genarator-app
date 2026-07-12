package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.clerk.Clerk
import com.example.core.utils.EmailPollingWorker
import java.util.concurrent.TimeUnit

class MailApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Log.i("MailApplication", "Application onCreate: Initializing notification channels and WorkManager...")
        
        // Initialize Clerk SDK
        try {
            Clerk.initialize(
                this,
                publishableKey = "pk_test_cGxlYXNpbmctcGhvZW5peC0xOS5jbGVyay5hY2NvdW50cy5kZXYk"
            )
            Log.i("MailApplication", "Clerk SDK initialized successfully.")
        } catch (e: Exception) {
            Log.e("MailApplication", "Failed to initialize Clerk: ${e.localizedMessage}")
        }
        
        createNotificationChannel()
        scheduleBackgroundPolling()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "New Email Alerts"
            val descriptionText = "Notifies you when secure temporary emails arrive."
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(EmailPollingWorker.CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
            }
            val notificationManager: NotificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
            Log.d("MailApplication", "Notification channel created.")
        }
    }

    private fun scheduleBackgroundPolling() {
        try {
            val workRequest = PeriodicWorkRequestBuilder<EmailPollingWorker>(15, TimeUnit.MINUTES)
                .addTag(EmailPollingWorker.WORK_TAG)
                .build()

            WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                EmailPollingWorker.WORK_TAG,
                ExistingPeriodicWorkPolicy.KEEP, // Keeps existing work, preventing multiple redundant schedules
                workRequest
            )
            Log.i("MailApplication", "Periodic email polling work scheduled successfully.")
        } catch (e: Exception) {
            Log.e("MailApplication", "Failed to schedule periodic polling: ${e.localizedMessage}")
        }
    }
}
