package com.example.core.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.core.data.AppDatabase
import com.example.core.data.MailRepository
import kotlinx.coroutines.*

class EmailForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollingJob: Job? = null

    companion object {
        const val SERVICE_CHANNEL_ID = "temp_mail_service_channel"
        const val SERVICE_NOTIFICATION_ID = 9001
        const val POLLING_INTERVAL_MS = 5000L // 5 seconds for instant updates
    }

    override fun onCreate() {
        super.onCreate()
        Log.i("EmailForegroundService", "Service onCreate: Creating notification channel and starting foreground...")
        createServiceNotificationChannel()
        startServiceForeground()
        startPollingLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i("EmailForegroundService", "Service onStartCommand triggered.")
        startServiceForeground()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i("EmailForegroundService", "onTaskRemoved: App swiped away. Scheduling restart...")
        
        val restartServiceIntent = Intent(applicationContext, EmailForegroundService::class.java).apply {
            setPackage(packageName)
        }
        val restartServicePendingIntent = PendingIntent.getService(
            applicationContext,
            1,
            restartServiceIntent,
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmService = applicationContext.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        val triggerTime = System.currentTimeMillis() + 1000
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmService.setExactAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP,
                triggerTime,
                restartServicePendingIntent
            )
        } else {
            alarmService.set(
                android.app.AlarmManager.RTC_WAKEUP,
                triggerTime,
                restartServicePendingIntent
            )
        }
        
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i("EmailForegroundService", "Service onDestroy: Stopping polling loop...")
        pollingJob?.cancel()
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startServiceForeground() {
        val notification = NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setContentTitle("Real-time Mail Monitor")
            .setContentText("Checking for incoming secure messages instantly...")
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(SERVICE_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e("EmailForegroundService", "Failed to start service in foreground: ${e.localizedMessage}")
        }
    }

    private fun createServiceNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Real-time Mail Monitor"
            val descriptionText = "Keeps the real-time background mail monitor running securely."
            val channel = NotificationChannel(
                SERVICE_CHANNEL_ID,
                name,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = descriptionText
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun startPollingLoop() {
        pollingJob?.cancel()
        pollingJob = serviceScope.launch {
            val database = AppDatabase.getDatabase(applicationContext)
            val repository = MailRepository(applicationContext, database)
            
            // Track inboxes that have had their first "warm-up" check in this service run
            val initializedInboxes = java.util.Collections.synchronizedSet(mutableSetOf<String>())

            while (isActive) {
                try {
                    val activeUser = database.userDao().getActiveUser()
                    if (activeUser != null) {
                        val inboxes = database.inboxDao().getAllInboxesLocal()
                        val isOnline = NetworkUtils.isNetworkAvailable(applicationContext)

                        if (inboxes.isNotEmpty() && isOnline) {
                            val config = repository.getSupabaseConfig()
                            if (config.isSupabaseEnabled) {
                                for (inbox in inboxes) {
                                    try {
                                        val existingMessageIds = database.messageDao()
                                            .getAllMessagesLocal()
                                            .filter { it.inboxId == inbox.id }
                                            .map { it.id }
                                            .toSet()

                                        val isFirstSyncForSession = inbox.id !in initializedInboxes

                                        // Fetch latest messages from remote
                                        repository.fetchMessagesForInbox(inbox.id)

                                        val currentMessages = database.messageDao()
                                            .getAllMessagesLocal()
                                            .filter { it.inboxId == inbox.id }

                                        val newMessages = currentMessages.filter { it.id !in existingMessageIds }

                                        // Only show notifications if this is NOT the very first warm-up check for this inbox
                                        if (!isFirstSyncForSession) {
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
                                        } else {
                                            Log.d("EmailForegroundService", "Warm-up sync complete for inbox: ${inbox.emailAddress}")
                                            initializedInboxes.add(inbox.id)
                                        }
                                    } catch (e: Exception) {
                                        Log.e("EmailForegroundService", "Error syncing inbox ${inbox.emailAddress}: ${e.localizedMessage}")
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("EmailForegroundService", "Error in service polling loop: ${e.localizedMessage}")
                }
                delay(POLLING_INTERVAL_MS)
            }
        }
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
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("EXTRA_INBOX_ID", inboxId)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, EmailPollingWorker.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permission = android.Manifest.permission.POST_NOTIFICATIONS
                if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    NotificationManagerCompat.from(this).notify(msgId, notification)
                } else {
                    Log.w("EmailForegroundService", "Notification permission not granted; skipping notification.")
                }
            } else {
                NotificationManagerCompat.from(this).notify(msgId, notification)
            }
        } catch (securityEx: SecurityException) {
            Log.e("EmailForegroundService", "Permission missing to show notification", securityEx)
        }
    }
}
