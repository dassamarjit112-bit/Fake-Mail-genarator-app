package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.features.MainViewModel
import com.example.features.dashboard.NavigationHub
import com.example.ui.theme.MyApplicationTheme
import com.example.core.utils.EmailForegroundService

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Ensure real-time email polling service is running in foreground
        try {
            val serviceIntent = Intent(this, EmailForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Failed to start EmailForegroundService: ${e.localizedMessage}")
        }
        
        // Handle incoming notification intent extra on cold start
        intent?.getStringExtra("EXTRA_INBOX_ID")?.let { inboxId ->
            viewModel.handleNotificationIntent(inboxId)
        }
        handleDeepLink(intent)

        // Dynamic notification permission check on entering the app (for Android 13+ / API 33+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        enableEdgeToEdge()
        setContent {
            val isDark by viewModel.isDarkMode.collectAsState()
            MyApplicationTheme(darkTheme = isDark) {
                NavigationHub(
                    viewModel = viewModel,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("EXTRA_INBOX_ID")?.let { inboxId ->
            viewModel.handleNotificationIntent(inboxId)
        }
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data ?: return
        android.util.Log.i("MainActivity", "Received deep link: $uri")
        val isSupabaseScheme = uri.scheme == "supabase-mail" && uri.host == "callback"
        val isLocalhostScheme = (uri.scheme == "http" || uri.scheme == "https") && uri.host == "localhost" && uri.port == 3000
        if (isSupabaseScheme || isLocalhostScheme) {
            // Check fragment first (standard OAuth format: #access_token=...)
            val fragment = uri.fragment
            var accessToken = ""
            if (!fragment.isNullOrBlank()) {
                val params = fragment.split("&").associate {
                    val parts = it.split("=")
                    if (parts.size >= 2) parts[0] to parts[1] else "" to ""
                }
                accessToken = params["access_token"] ?: ""
            }
            // Fallback to query parameters
            if (accessToken.isBlank()) {
                accessToken = uri.getQueryParameter("access_token") ?: ""
            }

            if (accessToken.isNotBlank()) {
                android.util.Log.i("MainActivity", "Deep link parsed access token successfully!")
                viewModel.handleOAuthAccessToken(accessToken)
            } else {
                android.util.Log.e("MainActivity", "Deep link did not contain an access_token")
            }
        }
    }
}
