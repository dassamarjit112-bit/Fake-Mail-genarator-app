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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.features.MainViewModel
import com.example.features.dashboard.NavigationHub
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

    override fun onStart() {
        super.onStart()
        viewModel.setAppInForeground(true)
    }

    override fun onStop() {
        super.onStop()
        viewModel.setAppInForeground(false)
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
        // Restrict OAuth callbacks strictly to the app's custom deep-link scheme
        val isSupabaseScheme = uri.scheme == "supabase-mail" && uri.host == "callback"
        if (!isSupabaseScheme) return

        val fragment = uri.fragment
        var accessToken = ""
        if (!fragment.isNullOrBlank()) {
            val params = fragment.split("&").associate {
                val parts = it.split("=")
                if (parts.size >= 2) parts[0] to parts[1] else "" to ""
            }
            accessToken = params["access_token"] ?: ""
        }
        if (accessToken.isBlank()) {
            accessToken = uri.getQueryParameter("access_token") ?: ""
        }

        if (accessToken.isNotBlank()) {
            viewModel.handleOAuthAccessToken(accessToken)
        }
    }
}
