package com.example.core.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.core.data.AppDatabase
import com.example.core.data.MailRepository
import com.example.core.network.EgressMonitor

class EmailPollingWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        Log.d("EmailPollingWorker", "Low-egress background email check started...")

        try {
            if (!NetworkUtils.isNetworkAvailable(context)) {
                Log.d("EmailPollingWorker", "Device offline. Skipping background check.")
                return Result.success()
            }

            if (EgressMonitor.isCircuitOpen()) {
                Log.w("EmailPollingWorker", "Supabase circuit breaker is open. Skipping background check.")
                return Result.success()
            }

            val database = AppDatabase.getDatabase(context)
            val repository = MailRepository(context, database)

            if (repository.isAutoSyncPaused()) {
                Log.d("EmailPollingWorker", "Auto-sync paused by user. Skipping background check.")
                return Result.success()
            }

            // Skip network traffic completely when logged out (no synthetic keep-alive ping!)
            val activeUser = database.userDao().getActiveUser()
            if (activeUser == null) {
                Log.d("EmailPollingWorker", "No active user logged in. Skipping background check.")
                return Result.success()
            }

            val config = repository.getSupabaseConfig()
            if (!config.isSupabaseEnabled || config.url.isBlank() || config.anonKey.isBlank()) {
                return Result.success()
            }

            // Only poll inboxes belonging to the active user (capped to 25 most recent)
            val inboxes = database.inboxDao().getInboxesForUserLocal(activeUser.id).take(25)
            if (inboxes.isEmpty()) {
                return Result.success()
            }

            // Single batched, incremental, metadata-only PostgREST query for ALL inboxes at once
            val newMessages = repository.fetchNewMessageSummariesBatch(inboxes.map { it.id })
            if (newMessages.isEmpty()) {
                return Result.success()
            }

            val inboxById = inboxes.associateBy { it.id }
            for (msg in newMessages.take(5)) {
                val inbox = inboxById[msg.inboxId] ?: continue
                showEmailNotification(
                    inboxId = inbox.id,
                    inboxAddress = inbox.emailAddress,
                    sender = msg.sender ?: "Unknown Sender",
                    subject = msg.subject ?: "No Subject",
                    msgId = msg.id.hashCode()
                )
            }
        } catch (e: Exception) {
            Log.e("EmailPollingWorker", "Background check error: ${e.localizedMessage}")
            // Do not blindly retry on quota/network errors to avoid retry storms
            return Result.success()
        }

        return Result.success()
    }

    private fun showEmailNotification(
        inboxId: String,
        inboxAddress: String,
        sender: String,
        subject: String,
        msgId: Int
    ) {
        createNotificationChannel()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("EXTRA_INBOX_ID", inboxId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            msgId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(sender)
            .setContentText(subject)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(sender)
                    .setSummaryText(inboxAddress)
                    .bigText("Subject: $subject\nTap to load email content.")
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permission = android.Manifest.permission.POST_NOTIFICATIONS
                if (context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    NotificationManagerCompat.from(context).notify(msgId, notification)
                }
            } else {
                NotificationManagerCompat.from(context).notify(msgId, notification)
            }
        } catch (securityEx: SecurityException) {
            Log.e("EmailPollingWorker", "Permission missing to show notification", securityEx)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "New Email Alerts"
            val descriptionText = "Notifies you when secure temporary emails arrive."
            val importance = NotificationManager.IMPORTANCE_DEFAULT
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
            }
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "temp_mail_notifications_channel"
        const val WORK_TAG = "temp_mail_polling_work"
    }
}
