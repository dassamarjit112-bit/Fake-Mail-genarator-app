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
import com.example.core.data.MessageEntity
import com.example.core.network.SupabaseApi

class EmailPollingWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        Log.d("EmailPollingWorker", "Background email polling and keep-alive started...")

        try {
            val database = AppDatabase.getDatabase(context)
            val repository = MailRepository(context, database)

            // 1. Supabase Always-Active Keep Alive Ping
            val config = repository.getSupabaseConfig()
            if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
                try {
                    val api = SupabaseApi.createService(config.url)
                    // Call a lightweight query to keep the Supabase PostgreSQL active
                    api.getUser(
                        deviceToken = "eq.supabase_keep_alive_ping",
                        apiKey = config.anonKey,
                        authHeader = "Bearer ${config.anonKey}"
                    )
                    Log.i("EmailPollingWorker", "Supabase keep-alive ping successful.")
                } catch (e: Exception) {
                    Log.e("EmailPollingWorker", "Supabase keep-alive ping failed: ${e.localizedMessage}")
                }
            }

            // 2. Active User Check
            val activeUser = database.userDao().getActiveUser()
            if (activeUser == null) {
                Log.d("EmailPollingWorker", "No active user logged in. Skipping inbox polling.")
                return Result.success()
            }

            // 3. Sync and Poll Inboxes
            val inboxes = database.inboxDao().getAllInboxesLocal()
            if (inboxes.isEmpty()) {
                Log.d("EmailPollingWorker", "No active temporary mailboxes found to poll.")
                return Result.success()
            }

            // Check online state before background polling
            val isOnline = com.example.core.utils.NetworkUtils.isNetworkAvailable(context)
            if (!isOnline) {
                Log.d("EmailPollingWorker", "Device is offline. Skipping background polling.")
                return Result.success()
            }

            if (config.isSupabaseEnabled) {
                // Poll each inbox from Supabase
                for (inbox in inboxes) {
                    try {
                        // Gather list of existing messages before syncing
                        val existingMessageIds = database.messageDao()
                            .getAllMessagesLocal()
                            .filter { it.inboxId == inbox.id }
                            .map { it.id }
                            .toSet()

                        // Sync messages from Supabase
                        repository.fetchMessagesForInbox(inbox.id)

                        // Inspect newly loaded messages
                        val currentMessages = database.messageDao()
                            .getAllMessagesLocal()
                            .filter { it.inboxId == inbox.id }

                        val newMessages = currentMessages.filter { it.id !in existingMessageIds }

                        if (existingMessageIds.isNotEmpty()) {
                            for (msg in newMessages) {
                                val plainPreview = stripHtml(msg.htmlContent)
                                showEmailNotification(
                                    inboxId = inbox.id,
                                    inboxAddress = inbox.emailAddress,
                                    sender = msg.sender ?: "Unknown Sender",
                                    subject = msg.subject ?: "No Subject",
                                    contentPreview = plainPreview,
                                    msgId = msg.id.hashCode()
                                )
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("EmailPollingWorker", "Failed to sync inbox ${inbox.emailAddress}: ${e.localizedMessage}")
                    }
                }
            }

        } catch (e: Exception) {
            Log.e("EmailPollingWorker", "Uncaught error during worker execution: ${e.localizedMessage}")
            return Result.retry()
        }

        return Result.success()
    }

    private fun stripHtml(html: String?): String {
        if (html.isNullOrBlank()) return "No content preview available."
        val regex = Regex("<[^>]*>")
        val cleaned = html.replace(regex, " ").replace(Regex("\\s+"), " ").trim()
        return if (cleaned.length > 120) cleaned.substring(0, 120) + "..." else cleaned
    }

    private fun showEmailNotification(
        inboxId: String,
        inboxAddress: String,
        sender: String,
        subject: String,
        contentPreview: String,
        msgId: Int
    ) {
        // Ensure channel is created before dispatching
        createNotificationChannel()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("EXTRA_INBOX_ID", inboxId)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat) // Clean system fallback icon
            .setContentTitle(sender)
            .setContentText(subject)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(sender)
                    .setSummaryText(inboxAddress)
                    .bigText("Subject: $subject\n\n$contentPreview")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        try {
            // Respect notification permission check
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permission = android.Manifest.permission.POST_NOTIFICATIONS
                if (context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    NotificationManagerCompat.from(context).notify(msgId, notification)
                } else {
                    Log.w("EmailPollingWorker", "Notification permission was not granted; skipping notification.")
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
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
                enableVibration(true)
            }
            val notificationManager: NotificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "temp_mail_notifications_channel"
        const val WORK_TAG = "temp_mail_polling_work"
    }
}
