package com.example.core.utils

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * Deprecated high-egress 5-second foreground polling service.
 * Kept as a no-op stopSelf() stub so any pending OS restart intents from previous app versions
 * terminate immediately instead of polling Supabase 24/7 in the background.
 * Background checks are now handled cleanly by EmailPollingWorker (hourly, batched, incremental).
 */
class EmailForegroundService : Service() {

    companion object {
        const val SERVICE_CHANNEL_ID = "temp_mail_service_channel"
        const val SERVICE_NOTIFICATION_ID = 9001
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i("EmailForegroundService", "Stopping legacy 5s polling service to prevent Supabase egress drain.")
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
