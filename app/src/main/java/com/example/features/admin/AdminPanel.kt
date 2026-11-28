package com.example.features.admin

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import com.example.core.data.UserEntity
import com.example.core.data.InboxEntity
import com.example.core.data.MessageEntity
import com.example.features.MainViewModel
import com.example.core.utils.HtmlUtils.ensureUnescapedHtml

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPanel(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val globalUsers by viewModel.globalUsers.collectAsState()
    val globalInboxes by viewModel.globalInboxes.collectAsState()
    val globalMessages by viewModel.globalMessages.collectAsState()
    val hasMoreUsers by viewModel.hasMoreGlobalUsers.collectAsState()
    val hasMoreInboxes by viewModel.hasMoreGlobalInboxes.collectAsState()
    val hasMoreMessages by viewModel.hasMoreGlobalMessages.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) }
    
    // Search queries for each tab
    var userSearchQuery by remember { mutableStateOf("") }
    var emailSearchQuery by remember { mutableStateOf("") }
    var messageSearchQuery by remember { mutableStateOf("") }

    // Dialog state for direct transfers
    var showTransferDialogForInbox by remember { mutableStateOf<InboxEntity?>(null) }
    var showRlsHelpDialog by remember { mutableStateOf(false) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    // Lazy-load ONLY the currently opened Admin tab (25 rows/page) instead of draining all tables on mount
    LaunchedEffect(activeTab) {
        when (activeTab) {
            0 -> if (globalUsers.isEmpty()) viewModel.fetchGlobalUsers(append = false)
            2 -> if (globalInboxes.isEmpty()) viewModel.fetchGlobalInboxes(append = false)
            3 -> if (globalMessages.isEmpty()) viewModel.fetchGlobalMessages(append = false)
            4 -> viewModel.refreshAllSupportMessagesForAdmin(force = false)
        }
    }

    if (showRlsHelpDialog) {
        AlertDialog(
            onDismissRequest = { showRlsHelpDialog = false },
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
                        text = "If inboxes, messages, or admin lists show empty or 'check RLS policies' error, your Supabase tables require Row Level Security policies.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "The complete schema, auto-user sync trigger, and RLS policies are available in supabase_schema_and_rls.sql.",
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
                TextButton(onClick = { showRlsHelpDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Global Admin Secure Panel",
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        when (activeTab) {
                            0 -> viewModel.fetchGlobalUsers(append = false)
                            2 -> viewModel.fetchGlobalInboxes(append = false)
                            3 -> viewModel.fetchGlobalMessages(append = false)
                            4 -> viewModel.refreshAllSupportMessagesForAdmin(force = true)
                        }
                        Toast.makeText(context, "Refreshing admin data...", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Data",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { showRlsHelpDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.HelpOutline,
                            contentDescription = "Supabase RLS Setup",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            // Global Statistics Banner Row (Total Users, Total Mails, Total Messages)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Total Users Card
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(16.dp)
                        ),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.People,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "TOTAL USERS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = "${globalUsers.size}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Total Mailboxes Card
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(16.dp)
                        ),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "TOTAL MAILS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = "${globalInboxes.size}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }

                // Total Messages Card
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(16.dp)
                        ),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.25f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Message,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "MESSAGES",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = "${globalMessages.size}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            // Scrollable TabRow with four tabs (Accounts, Transfer, Emails, Messages)
            ScrollableTabRow(
                selectedTabIndex = activeTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                edgePadding = 16.dp,
                indicator = { tabPositions ->
                    if (activeTab < tabPositions.size) {
                        TabRowDefaults.SecondaryIndicator(
                            Modifier.tabIndicatorOffset(tabPositions[activeTab]),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            ) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = { Text("Accounts") },
                    icon = { Icon(Icons.Default.People, contentDescription = null) }
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = { Text("Transfer") },
                    icon = { Icon(Icons.Default.SwapCalls, contentDescription = null) }
                )
                Tab(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    text = { Text("Emails") },
                    icon = { Icon(Icons.Default.Email, contentDescription = null) }
                )
                Tab(
                    selected = activeTab == 3,
                    onClick = { activeTab = 3 },
                    text = { Text("Messages") },
                    icon = { Icon(Icons.Default.Message, contentDescription = null) }
                )
                Tab(
                    selected = activeTab == 4,
                    onClick = { activeTab = 4 },
                    text = { Text("Support") },
                    icon = { Icon(Icons.Default.SupportAgent, contentDescription = null) }
                )
            }

            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut()
                },
                label = "AdminTabs",
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
            ) { tab ->
                when (tab) {
                    0 -> AdminAccountsTab(
                        users = globalUsers,
                        searchQuery = userSearchQuery,
                        hasMore = hasMoreUsers,
                        onLoadMore = { viewModel.fetchGlobalUsers(append = true) },
                        onSearchQueryChange = {
                            userSearchQuery = it
                            viewModel.searchGlobalUsers(it)
                        },
                        onToggleAdmin = { userId, makeAdmin ->
                            viewModel.toggleAdminPrivilege(userId, makeAdmin)
                            Toast.makeText(context, "Permissions updated", Toast.LENGTH_SHORT).show()
                        },
                        onDeleteUser = { userId ->
                            viewModel.deleteUser(userId)
                            Toast.makeText(context, "User record purged", Toast.LENGTH_SHORT).show()
                        }
                    )
                    1 -> AdminTransferTab(
                        viewModel = viewModel
                    )
                    2 -> AdminEmailsTab(
                        inboxes = globalInboxes,
                        users = globalUsers,
                        searchQuery = emailSearchQuery,
                        hasMore = hasMoreInboxes,
                        onLoadMore = { viewModel.fetchGlobalInboxes(append = true) },
                        onSearchQueryChange = { emailSearchQuery = it },
                        onTransferClick = { inbox ->
                            showTransferDialogForInbox = inbox
                        },
                        onDeleteClick = { inboxId ->
                            viewModel.deleteInboxGlobal(inboxId) { success ->
                                if (success) {
                                    Toast.makeText(context, "Inbox deleted successfully", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Failed to delete inbox", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                    3 -> AdminMessagesTab(
                        messages = globalMessages,
                        inboxes = globalInboxes,
                        users = globalUsers,
                        searchQuery = messageSearchQuery,
                        hasMore = hasMoreMessages,
                        onLoadMore = { viewModel.fetchGlobalMessages(append = true) },
                        onSearchQueryChange = { messageSearchQuery = it },
                        onTransferClick = { message ->
                            val associatedInbox = globalInboxes.find { it.id == message.inboxId }
                            if (associatedInbox != null) {
                                showTransferDialogForInbox = associatedInbox
                            } else {
                                Toast.makeText(context, "Associated mailbox not found for direct transfer", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDeleteClick = { messageId ->
                            viewModel.deleteMessageGlobal(messageId) { success ->
                                if (success) {
                                    Toast.makeText(context, "Message deleted successfully", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Failed to delete message", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                    4 -> AdminSupportTab(
                        viewModel = viewModel
                    )
                }
            }
        }
    }

    // Direct Transfer Dialog
    if (showTransferDialogForInbox != null) {
        val inboxToTransfer = showTransferDialogForInbox!!
        var targetRecipientInput by remember { mutableStateOf("") }
        var isTransferring by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isTransferring) showTransferDialogForInbox = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Direct Mailbox Transfer", fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Transfer control of temporary address:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = inboxToTransfer.emailAddress,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = targetRecipientInput,
                        onValueChange = { targetRecipientInput = it },
                        label = { Text("Target Username or Registered Email") },
                        placeholder = { Text("e.g. JohnDoe or user@example.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val recipient = targetRecipientInput.trim()
                        if (recipient.isNotEmpty()) {
                            isTransferring = true
                            viewModel.transferInboxByAddress(
                                emailAddress = inboxToTransfer.emailAddress,
                                targetUsername = recipient,
                                onSuccess = {
                                    isTransferring = false
                                    showTransferDialogForInbox = null
                                    Toast.makeText(context, "Mailbox Transferred Successfully!", Toast.LENGTH_SHORT).show()
                                    viewModel.fetchGlobalInboxes(append = false)
                                },
                                onError = { error ->
                                    isTransferring = false
                                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            )
                        } else {
                            Toast.makeText(context, "Please enter recipient details", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !isTransferring
                ) {
                    if (isTransferring) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Text("Transfer Now")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showTransferDialogForInbox = null },
                    enabled = !isTransferring
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun AdminAccountsTab(
    users: List<UserEntity>,
    searchQuery: String,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit,
    onToggleAdmin: (String, Boolean) -> Unit,
    onDeleteUser: (String) -> Unit
) {
    // Client side filtering for maximum reactivity
    val filteredUsers = remember(users, searchQuery) {
        if (searchQuery.isBlank()) users
        else users.filter {
            it.username.contains(searchQuery, ignoreCase = true) ||
                    (it.deviceToken?.contains(searchQuery, ignoreCase = true) == true) ||
                    it.id.contains(searchQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = { Text("Search Database Users") },
                placeholder = { Text("Enter username, email or UID...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search Icon") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear Search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            )
        }

        item {
            Text(
                text = "GLOBAL ACCESS REGISTRY (${filteredUsers.size})",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        items(filteredUsers, key = { it.id }) { user ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .padding(14.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = user.username,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold
                            )
                            if (user.isAdmin) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Badge(containerColor = MaterialTheme.colorScheme.error) {
                                    Text("ADMIN", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                        Text(
                            text = "Email: ${user.deviceToken}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "UID: ${user.id}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onToggleAdmin(user.id, !user.isAdmin) }
                        ) {
                            Icon(
                                imageVector = if (user.isAdmin) Icons.Default.Shield else Icons.Default.AddModerator,
                                contentDescription = "Toggle Permissions",
                                tint = if (user.isAdmin) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                            )
                        }

                        IconButton(
                            onClick = { onDeleteUser(user.id) }
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteForever,
                                contentDescription = "Purge Account",
                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                            )
                        }
                    }
                }
            }
        }

        if (hasMore) {
            item {
                OutlinedButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Load More Users (25)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun AdminTransferTab(
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    var adminTransferEmail by remember { mutableStateOf("") }
    var adminTransferTargetUsername by remember { mutableStateOf("") }
    var isExecuting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "GLOBAL MAILBOX TRANSFER CONTROL",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )

                Text(
                    text = "As administrator, you can transfer ownership of ANY temporary mailbox to ANY registered user by entering their username or email address.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = adminTransferEmail,
                    onValueChange = { adminTransferEmail = it },
                    label = { Text("Source Email Address") },
                    placeholder = { Text("e.g. hello@realmail.shop") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = adminTransferTargetUsername,
                    onValueChange = { adminTransferTargetUsername = it },
                    label = { Text("Recipient Account Username or Email") },
                    placeholder = { Text("e.g. JohnDoe or user@example.com") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        val email = adminTransferEmail.trim()
                        val targetUser = adminTransferTargetUsername.trim()
                        if (email.isNotEmpty() && targetUser.isNotEmpty()) {
                            isExecuting = true
                            viewModel.transferInboxByAddress(
                                emailAddress = email,
                                targetUsername = targetUser,
                                onSuccess = {
                                    isExecuting = false
                                    adminTransferEmail = ""
                                    adminTransferTargetUsername = ""
                                    Toast.makeText(context, "Admin Transfer Completed Successfully!", Toast.LENGTH_SHORT).show()
                                    viewModel.fetchGlobalInboxes(append = false)
                                },
                                onError = { error ->
                                    isExecuting = false
                                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            )
                        } else {
                            Toast.makeText(context, "Please fill in all transfer fields", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isExecuting
                ) {
                    if (isExecuting) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.ForwardToInbox, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Execute Overwrite Transfer", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun AdminEmailsTab(
    inboxes: List<InboxEntity>,
    users: List<UserEntity>,
    searchQuery: String,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit,
    onTransferClick: (InboxEntity) -> Unit,
    onDeleteClick: (String) -> Unit
) {
    val filteredInboxes = remember(inboxes, users, searchQuery) {
        if (searchQuery.isBlank()) inboxes
        else inboxes.filter { inbox ->
            val ownerEmail = users.find { it.id == inbox.userId }?.deviceToken ?: ""
            inbox.emailAddress.contains(searchQuery, ignoreCase = true) ||
                    inbox.userId.contains(searchQuery, ignoreCase = true) ||
                    ownerEmail.contains(searchQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = { Text("Search Temporary Mailboxes") },
                placeholder = { Text("Enter email address or owner email/UID...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search Icon") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear Search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            )
        }

        item {
            Text(
                text = "GLOBAL MAILBOX REGISTRY (${filteredInboxes.size})",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        if (filteredInboxes.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No temporary mailboxes found.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(filteredInboxes, key = { it.id }) { inbox ->
            val ownerEmail = users.find { it.id == inbox.userId }?.deviceToken ?: "Unknown User (${inbox.userId})"

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = inbox.emailAddress,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Owner Email: $ownerEmail",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Created: ${inbox.createdAt?.take(19)?.replace("T", " ") ?: "Unknown"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Direct transfer button
                        IconButton(onClick = { onTransferClick(inbox) }) {
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = "Direct Transfer",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }

                        // Delete button
                        IconButton(onClick = { onDeleteClick(inbox.id) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Purge Mailbox",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }

        if (hasMore) {
            item {
                OutlinedButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Load More Mailboxes (25)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun AdminMessagesTab(
    messages: List<MessageEntity>,
    inboxes: List<InboxEntity>,
    users: List<UserEntity>,
    searchQuery: String,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit,
    onTransferClick: (MessageEntity) -> Unit,
    onDeleteClick: (String) -> Unit
) {
    val filteredMessages = remember(messages, inboxes, users, searchQuery) {
        if (searchQuery.isBlank()) messages
        else messages.filter { msg ->
            val assocInbox = inboxes.find { it.id == msg.inboxId }
            val ownerEmail = assocInbox?.let { ib -> users.find { it.id == ib.userId }?.deviceToken } ?: ""
            (msg.sender ?: "").contains(searchQuery, ignoreCase = true) ||
                    (msg.subject ?: "").contains(searchQuery, ignoreCase = true) ||
                    (msg.htmlContent ?: "").contains(searchQuery, ignoreCase = true) ||
                    msg.inboxId.contains(searchQuery, ignoreCase = true) ||
                    ownerEmail.contains(searchQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                label = { Text("Search Messages") },
                placeholder = { Text("Enter sender, subject, body or owner email...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search Icon") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear Search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            )
        }

        item {
            Text(
                text = "SYSTEM MESSAGES LOG (${filteredMessages.size})",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        if (filteredMessages.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No system messages logged.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(filteredMessages, key = { it.id }) { message ->
            val associatedInbox = inboxes.find { it.id == message.inboxId }
            val recipientEmail = associatedInbox?.emailAddress ?: "Inbox: ${message.inboxId}"
            val ownerEmail = associatedInbox?.let { ib -> users.find { it.id == ib.userId }?.deviceToken } ?: "Unknown User"
            
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "To: $recipientEmail",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Owner Email: $ownerEmail",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "From: ${message.sender ?: "Unknown Sender"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Direct transfer button
                            IconButton(onClick = { onTransferClick(message) }) {
                                Icon(
                                    imageVector = Icons.Default.SwapHoriz,
                                    contentDescription = "Transfer Inbox",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            // Delete button
                            IconButton(onClick = { onDeleteClick(message.id) }) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete Message",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = message.subject ?: "(No Subject)",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val plainBody = remember(message.htmlContent) {
                        val raw = message.htmlContent
                        if (raw.isNullOrBlank()) {
                            "Metadata summary (HTML body omitted to conserve egress)"
                        } else {
                            try {
                                val unescaped = ensureUnescapedHtml(raw)
                                HtmlCompat.fromHtml(unescaped, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
                                    .replace('\n', ' ').trim()
                            } catch (e: Exception) {
                                raw
                            }
                        }
                    }
                    Text(
                        text = plainBody.ifBlank { "(Empty Body)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = "Received: ${message.createdAt?.take(19)?.replace("T", " ") ?: "Unknown"}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
        }

        if (hasMore) {
            item {
                OutlinedButton(
                    onClick = onLoadMore,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Load More Messages (25)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminSupportTab(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val allMessages by viewModel.allSupportMessagesForAdmin.collectAsState()
    
    var selectedMessageForReply by remember { mutableStateOf<com.example.core.data.SupportMessageEntity?>(null) }
    var replyText by remember { mutableStateOf("") }
    var isSendingReply by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "SUPPORT DESK CONSOLE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Manage and reply to user support requests",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { viewModel.refreshAllSupportMessagesForAdmin() }) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Support Messages")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (allMessages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.SupportAgent,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "No Support Messages",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(allMessages) { msg ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), CircleShape)
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = msg.senderUsername,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                
                                Box(
                                    modifier = Modifier
                                        .background(
                                            if (msg.isReplied) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (msg.isReplied) "REPLIED" else "PENDING",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Black,
                                        color = if (msg.isReplied) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = "Query:",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = msg.messageText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            if (msg.isReplied && !msg.replyText.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.1f))
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Our Response:",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = msg.replyText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = msg.repliedAt?.take(16)?.replace("T", " ") ?: "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            } else {
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        replyText = ""
                                        selectedMessageForReply = msg
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Reply, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Reply to Query", fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Submitted: ${msg.createdAt?.take(16)?.replace("T", " ") ?: ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.align(Alignment.End)
                            )
                        }
                    }
                }
            }
        }
    }

    // Reply Dialog
    selectedMessageForReply?.let { msg ->
        AlertDialog(
            onDismissRequest = { selectedMessageForReply = null },
            title = {
                Text(
                    text = "Reply to ${msg.senderUsername}",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "User Message:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = msg.messageText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    OutlinedTextField(
                        value = replyText,
                        onValueChange = { replyText = it },
                        label = { Text("Write your response...") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmedText = replyText.trim()
                        if (trimmedText.isNotEmpty()) {
                            isSendingReply = true
                            viewModel.replySupportMessage(msg.id, trimmedText) { success ->
                                isSendingReply = false
                                if (success) {
                                    selectedMessageForReply = null
                                    Toast.makeText(context, "Reply dispatched!", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Failed to send response.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    enabled = replyText.trim().isNotEmpty() && !isSendingReply
                ) {
                    if (isSendingReply) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Send Reply")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedMessageForReply = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
