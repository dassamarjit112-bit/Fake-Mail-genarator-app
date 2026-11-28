package com.example.features.account

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.lazy.LazyColumn
import com.example.features.MainViewModel
import com.example.features.admin.AdminPanel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeUser by viewModel.activeUser.collectAsState()

    var usernameInput by remember { mutableStateOf("") }

    var showAdminPanel by remember { mutableStateOf(false) }
    var showRlsDialog by remember { mutableStateOf(false) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    var showSupportDialog by remember { mutableStateOf(false) }
    var supportMessageText by remember { mutableStateOf("") }
    var isSendingSupport by remember { mutableStateOf(false) }
    val supportMsgs by viewModel.supportMessages.collectAsState()

    // Synchronize inputs with state once loaded
    LaunchedEffect(activeUser) {
        activeUser?.let {
            if (usernameInput.isEmpty()) {
                usernameInput = it.username
            }
        }
    }

    // Sync profile at most once per 10-minute cooldown when opening Account tab
    LaunchedEffect(Unit) {
        viewModel.syncUserProfile(force = false)
    }


    if (showAdminPanel) {
        // Full screen dialog wrapper for the Admin Panel
        Dialog(
            onDismissRequest = { showAdminPanel = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            AdminPanel(
                viewModel = viewModel,
                onDismiss = { showAdminPanel = false }
            )
        }
    }

    if (showRlsDialog) {
        AlertDialog(
            onDismissRequest = { showRlsDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Text("Supabase RLS Policy Setup", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "If syncing inboxes, messages, or admin lists fails with 401/403 or RLS policy errors, your Supabase tables need Row Level Security policies.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "1. Click the button below to copy the complete schema and RLS SQL.\n2. Open your Supabase Dashboard -> SQL Editor.\n3. Paste and click Run.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            clipboardManager.setText(
                                androidx.compose.ui.text.AnnotatedString(
                                    "-- Run in Supabase SQL Editor\n-- File: supabase_schema_and_rls.sql\n" +
                                    "ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;\n" +
                                    "ALTER TABLE public.inboxes ENABLE ROW LEVEL SECURITY;\n" +
                                    "ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;\n" +
                                    "ALTER TABLE public.support_messages ENABLE ROW LEVEL SECURITY;\n\n" +
                                    "CREATE OR REPLACE FUNCTION public.is_admin() RETURNS BOOLEAN AS $$\n" +
                                    "BEGIN RETURN EXISTS (SELECT 1 FROM public.users WHERE id::text = auth.uid()::text AND is_admin = true); END;\n" +
                                    "$$ LANGUAGE plpgsql SECURITY DEFINER STABLE SET search_path = public;\n\n" +
                                    "DROP POLICY IF EXISTS \"Users and anon can view profiles\" ON public.users;\n" +
                                    "DROP POLICY IF EXISTS \"Users can insert own profile\" ON public.users;\n" +
                                    "DROP POLICY IF EXISTS \"Users can update own profile\" ON public.users;\n" +
                                    "DROP POLICY IF EXISTS \"Admins can delete user\" ON public.users;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins can select inboxes\" ON public.inboxes;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins can insert inboxes\" ON public.inboxes;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins can update inboxes\" ON public.inboxes;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins can delete inboxes\" ON public.inboxes;\n" +
                                    "DROP POLICY IF EXISTS \"Users view messages of their inboxes\" ON public.messages;\n" +
                                    "DROP POLICY IF EXISTS \"Allow inserting messages for valid inboxes\" ON public.messages;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins can delete messages\" ON public.messages;\n" +
                                    "DROP POLICY IF EXISTS \"Users and admins view support tickets\" ON public.support_messages;\n" +
                                    "DROP POLICY IF EXISTS \"Users create support tickets\" ON public.support_messages;\n" +
                                    "DROP POLICY IF EXISTS \"Admins update support tickets\" ON public.support_messages;\n\n" +
                                    "CREATE POLICY \"Users and anon can view profiles\" ON public.users FOR SELECT USING (true);\n" +
                                    "CREATE POLICY \"Users can insert own profile\" ON public.users FOR INSERT WITH CHECK (auth.uid()::text = id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users can update own profile\" ON public.users FOR UPDATE USING (auth.uid()::text = id::text OR public.is_admin()) WITH CHECK (auth.uid()::text = id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Admins can delete user\" ON public.users FOR DELETE USING (public.is_admin());\n" +
                                    "CREATE POLICY \"Users and admins can select inboxes\" ON public.inboxes FOR SELECT USING (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users and admins can insert inboxes\" ON public.inboxes FOR INSERT WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users and admins can update inboxes\" ON public.inboxes FOR UPDATE USING (auth.uid()::text = user_id::text OR public.is_admin()) WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users and admins can delete inboxes\" ON public.inboxes FOR DELETE USING (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users view messages of their inboxes\" ON public.messages FOR SELECT USING (EXISTS (SELECT 1 FROM public.inboxes WHERE inboxes.id::text = messages.inbox_id::text AND (inboxes.user_id::text = auth.uid()::text OR public.is_admin())));\n" +
                                    "CREATE POLICY \"Allow inserting messages for valid inboxes\" ON public.messages FOR INSERT WITH CHECK (EXISTS (SELECT 1 FROM public.inboxes WHERE inboxes.id::text = messages.inbox_id::text) OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users and admins can delete messages\" ON public.messages FOR DELETE USING (EXISTS (SELECT 1 FROM public.inboxes WHERE inboxes.id::text = messages.inbox_id::text AND (inboxes.user_id::text = auth.uid()::text OR public.is_admin())));\n" +
                                    "CREATE POLICY \"Users and admins view support tickets\" ON public.support_messages FOR SELECT USING (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Users create support tickets\" ON public.support_messages FOR INSERT WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());\n" +
                                    "CREATE POLICY \"Admins update support tickets\" ON public.support_messages FOR UPDATE USING (public.is_admin()) WITH CHECK (public.is_admin());\n"
                                )
                            )
                            Toast.makeText(context, "SQL copied to clipboard! Paste in Supabase SQL Editor.", Toast.LENGTH_LONG).show()
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Copy RLS SQL to Clipboard")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRlsDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ManageAccounts,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(
                            text = "Account & Settings",
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Theme Mode settings Card
            val isDarkTheme by viewModel.isDarkMode.collectAsState()
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isDarkTheme) Icons.Default.Bedtime else Icons.Default.WbSunny,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column {
                            Text(
                                text = "Dark Mode Theme",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (isDarkTheme) "Using elegant dark layout" else "Using bright and clean layout",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = isDarkTheme,
                        onCheckedChange = { viewModel.toggleDarkMode() },
                        modifier = Modifier.testTag("dark_mode_switch")
                    )
                }
            }

            // Supabase Egress Saver & Bandwidth Monitor Card
            val egressStats by viewModel.egressStats.collectAsState()
            val isAutoSyncPaused by viewModel.isAutoSyncPaused.collectAsState()
            var showUsageLog by remember { mutableStateOf(false) }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "EGRESS SAVER & SYNC",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = if (isAutoSyncPaused) "Auto-Sync Paused (Manual Only)" else "Low-Egress Mode Active",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Switch(
                            checked = !isAutoSyncPaused,
                            onCheckedChange = { viewModel.toggleAutoSyncPaused() },
                            modifier = Modifier.testTag("auto_sync_switch")
                        )
                    }

                    Text(
                        text = "Session Egress: ${com.example.core.network.EgressMonitor.formatBytes(egressStats.totalResponseBytes)}  •  Upload: ${com.example.core.network.EgressMonitor.formatBytes(egressStats.totalRequestBytes)}\nRequests: ${egressStats.totalRequests} (DB ${egressStats.postgrestRequests} / Auth ${egressStats.authRequests} / Paused ${egressStats.blockedByCircuitBreaker})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace
                    )

                    Text(
                        text = "Status: ${egressStats.lastStatusNote}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (egressStats.isCircuitOpen) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showUsageLog = !showUsageLog },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("toggle_usage_log_button")
                        ) {
                            Icon(
                                imageVector = if (showUsageLog) Icons.Default.ExpandLess else Icons.Default.Assessment,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (showUsageLog) "Hide Usage Log" else "Usage Log (${egressStats.recentLogs.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.resetEgressStats() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("reset_egress_stats_button")
                        ) {
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { showRlsDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("show_rls_sql_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Fix Supabase RLS Policies (Copy SQL)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    AnimatedVisibility(visible = showUsageLog) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (egressStats.topEndpoints.isNotEmpty()) {
                                Text(
                                    text = "TOP ENDPOINTS BY EGRESS",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                egressStats.topEndpoints.forEach { (endpoint, bytes) ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = endpoint,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = com.example.core.network.EgressMonitor.formatBytes(bytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                                )
                            }

                            Text(
                                text = "RECENT SANITIZED REQUESTS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (egressStats.recentLogs.isEmpty()) {
                                Text(
                                    text = "No network requests recorded in this session yet.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                egressStats.recentLogs.take(10).forEach { entry ->
                                    Text(
                                        text = "${entry.timestampLabel} [${entry.category}] ${entry.method} ${entry.endpoint} -> ${entry.statusCode} (${com.example.core.network.EgressMonitor.formatBytes(entry.responseBytes)}, ${entry.durationMs}ms)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = if (entry.statusCode >= 400 || entry.statusCode <= 0) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (egressStats.isCircuitOpen) {
                        Button(
                            onClick = { viewModel.resumeSupabaseNow() },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("retry_supabase_button")
                        ) {
                            Text("Retry Supabase Connection Now", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // User Active Profile Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "ACTIVE USER PROFILE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    OutlinedTextField(
                        value = usernameInput,
                        onValueChange = { usernameInput = it },
                        label = { Text("Set Profile Handle") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("username_handle_input")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            if (usernameInput.trim().isNotEmpty()) {
                                viewModel.updateUsername(usernameInput.trim())
                                Toast.makeText(context, "Username updated!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_username_button")
                    ) {
                        Text("Save Username Change", fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    Spacer(modifier = Modifier.height(14.dp))

                    // Logged-In Email and User Status Information
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Email Box
                        Card(
                            modifier = Modifier.weight(1.2f),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Email,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Logged-In Email",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = activeUser?.deviceToken ?: "Not Logged In",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        // User Status Box
                        val isAdmin = activeUser?.isAdmin == true
                        Card(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isAdmin) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.15f)
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f)
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isAdmin) {
                                                MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                                            } else {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isAdmin) Icons.Default.Shield else Icons.Default.Verified,
                                        contentDescription = null,
                                        tint = if (isAdmin) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "User Status",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = if (isAdmin) "Admin" else "Active",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (isAdmin) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    Button(
                        onClick = { viewModel.logout() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("logout_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                          ) {
                            Icon(
                                imageVector = Icons.Default.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Log Out", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }


            // Support & Help Desk Card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.15f),
                        RoundedCornerShape(28.dp)
                    )
                    .clickable {
                        viewModel.refreshSupportMessages()
                        showSupportDialog = true
                    },
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.LiveHelp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Column {
                            Text(
                                text = "Support & Help Desk",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Send messages and get help from Admins",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (showSupportDialog) {
                Dialog(
                    onDismissRequest = { showSupportDialog = false },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(28.dp)),
                        color = MaterialTheme.colorScheme.background,
                        tonalElevation = 6.dp
                    ) {
                        Scaffold(
                            topBar = {
                                CenterAlignedTopAppBar(
                                    title = {
                                        Text(
                                            text = "Help & Support",
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    },
                                    navigationIcon = {
                                        IconButton(onClick = { showSupportDialog = false }) {
                                            Icon(Icons.Default.Close, contentDescription = "Close")
                                        }
                                    },
                                    actions = {
                                        IconButton(onClick = { viewModel.refreshSupportMessages() }) {
                                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                                        }
                                    },
                                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.surface
                                    )
                                )
                            }
                        ) { padding ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .padding(16.dp)
                            ) {
                                // Support Messages list
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                ) {
                                    if (supportMsgs.isEmpty()) {
                                        Column(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.Center,
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.LiveHelp,
                                                contentDescription = null,
                                                modifier = Modifier.size(72.dp),
                                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                            )
                                            Spacer(modifier = Modifier.height(16.dp))
                                            Text(
                                                text = "No Support Messages Yet",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = "Send a message below and an administrator will reply to you shortly.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(horizontal = 24.dp)
                                            )
                                        }
                                    } else {
                                        androidx.compose.foundation.lazy.LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                            reverseLayout = true
                                        ) {
                                            val sortedMsgs = supportMsgs.sortedBy { it.createdAt }
                                            items(sortedMsgs.size) { index ->
                                                val msg = sortedMsgs[index]
                                                Column(
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    // User message bubble (Right side)
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(start = 40.dp),
                                                        contentAlignment = Alignment.CenterEnd
                                                    ) {
                                                        Card(
                                                            colors = CardDefaults.cardColors(
                                                                containerColor = MaterialTheme.colorScheme.primaryContainer
                                                            ),
                                                            shape = RoundedCornerShape(16.dp, 16.dp, 0.dp, 16.dp)
                                                        ) {
                                                            Column(modifier = Modifier.padding(12.dp)) {
                                                                Text(
                                                                    text = msg.messageText,
                                                                    style = MaterialTheme.typography.bodyMedium,
                                                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                                                )
                                                                Spacer(modifier = Modifier.height(4.dp))
                                                                Text(
                                                                    text = msg.createdAt?.take(16)?.replace("T", " ") ?: "Just now",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                                                    modifier = Modifier.align(Alignment.End)
                                                                )
                                                            }
                                                        }
                                                    }

                                                    // Admin Reply bubble (Left side) if exists
                                                    if (msg.isReplied && !msg.replyText.isNullOrBlank()) {
                                                        Spacer(modifier = Modifier.height(8.dp))
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(end = 40.dp),
                                                            contentAlignment = Alignment.CenterStart
                                                        ) {
                                                            Card(
                                                                colors = CardDefaults.cardColors(
                                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                                                                ),
                                                                shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 0.dp),
                                                                modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), RoundedCornerShape(16.dp, 16.dp, 16.dp, 0.dp))
                                                            ) {
                                                                Column(modifier = Modifier.padding(12.dp)) {
                                                                    Row(
                                                                        verticalAlignment = Alignment.CenterVertically,
                                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                    ) {
                                                                        Icon(
                                                                            imageVector = Icons.Default.SupportAgent,
                                                                            contentDescription = null,
                                                                            tint = MaterialTheme.colorScheme.secondary,
                                                                            modifier = Modifier.size(16.dp)
                                                                        )
                                                                        Text(
                                                                            text = "Admin Support Response",
                                                                            style = MaterialTheme.typography.labelSmall,
                                                                            fontWeight = FontWeight.Bold,
                                                                            color = MaterialTheme.colorScheme.secondary
                                                                        )
                                                                    }
                                                                    Spacer(modifier = Modifier.height(6.dp))
                                                                    Text(
                                                                        text = msg.replyText,
                                                                        style = MaterialTheme.typography.bodyMedium,
                                                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                                                    )
                                                                    Spacer(modifier = Modifier.height(4.dp))
                                                                    Text(
                                                                        text = msg.repliedAt?.take(16)?.replace("T", " ") ?: "",
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f),
                                                                        modifier = Modifier.align(Alignment.Start)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                // Message composer
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = supportMessageText,
                                        onValueChange = { supportMessageText = it },
                                        placeholder = { Text("How can we help you?") },
                                        maxLines = 3,
                                        shape = RoundedCornerShape(24.dp),
                                        modifier = Modifier.weight(1f),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                                            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                        )
                                    )

                                    IconButton(
                                        onClick = {
                                            val text = supportMessageText.trim()
                                            if (text.isNotEmpty()) {
                                                isSendingSupport = true
                                                viewModel.sendSupportMessage(text) { success ->
                                                    isSendingSupport = false
                                                    if (success) {
                                                        supportMessageText = ""
                                                        Toast.makeText(context, "Support message sent!", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, "Failed to send message. Stored locally.", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                        },
                                        enabled = supportMessageText.trim().isNotEmpty() && !isSendingSupport,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .background(
                                                if (supportMessageText.trim().isNotEmpty() && !isSendingSupport) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.surfaceVariant,
                                                CircleShape
                                            )
                                    ) {
                                        if (isSendingSupport) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Send,
                                                contentDescription = "Send",
                                                tint = if (supportMessageText.trim().isNotEmpty()) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }


            Spacer(modifier = Modifier.weight(1f))

            // Admin terminal gate (Visible ONLY if is_admin is true)
            if (activeUser?.isAdmin == true) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            showAdminPanel = true
                        }
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.error.copy(alpha = 0.4f),
                            RoundedCornerShape(20.dp)
                        ),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.1f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Admin Gate",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text(
                                text = "Admin Panel Secure",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = "Authorized Access Console.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
