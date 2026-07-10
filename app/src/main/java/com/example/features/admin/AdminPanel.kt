package com.example.features.admin

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.data.UserEntity
import com.example.features.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminPanel(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val globalUsers by viewModel.globalUsers.collectAsState()
    val currentInboxList by viewModel.inboxes.collectAsState()
    val currentMessageList by viewModel.messages.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    // Redirection router variables
    var sourceEmailInput by remember { mutableStateOf("") }
    var destinationEmailInput by remember { mutableStateOf("") }
    val redirectionRules = remember {
        mutableStateListOf(
            Pair("support@tempmail.io", "executive@company.com"),
            Pair("billing@tempmail.io", "finance@firm.org")
        )
    }

    LaunchedEffect(Unit) {
        viewModel.fetchGlobalUsers()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Global Admin Command Panel",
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
            // Admin subtabs
            TabRow(
                selectedTabIndex = activeTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        Modifier.tabIndicatorOffset(tabPositions[activeTab]),
                        color = MaterialTheme.colorScheme.primary
                    )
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
                    text = { Text("Router") },
                    icon = { Icon(Icons.Default.SwapCalls, contentDescription = null) }
                )
                Tab(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    text = { Text("Metrics") },
                    icon = { Icon(Icons.Default.Analytics, contentDescription = null) }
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
                        searchQuery = searchQuery,
                        onSearchQueryChange = {
                            searchQuery = it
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
                    1 -> AdminRouterTab(
                        viewModel = viewModel,
                        sourceEmail = sourceEmailInput,
                        onSourceChange = { sourceEmailInput = it },
                        destinationEmail = destinationEmailInput,
                        onDestinationChange = { destinationEmailInput = it },
                        rules = redirectionRules,
                        onAddRule = {
                            if (sourceEmailInput.isNotBlank() && destinationEmailInput.isNotBlank()) {
                                redirectionRules.add(Pair(sourceEmailInput.trim(), destinationEmailInput.trim()))
                                sourceEmailInput = ""
                                destinationEmailInput = ""
                                Toast.makeText(context, "Redirection routing path locked", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDeleteRule = { index ->
                            redirectionRules.removeAt(index)
                            Toast.makeText(context, "Routing rule severed", Toast.LENGTH_SHORT).show()
                        }
                    )
                    2 -> AdminMetricsTab(
                        activeInboxes = currentInboxList.size + 4, // Including simulated global targets
                        totalMessages = currentMessageList.size + 15,
                        memoryUsageBytes = 2048500L
                    )
                }
            }
        }
    }
}

@Composable
fun AdminAccountsTab(
    users: List<UserEntity>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleAdmin: (String, Boolean) -> Unit,
    onDeleteUser: (String) -> Unit
) {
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
                placeholder = { Text("Enter username...") },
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
                text = "GLOBAL ACCESS REGISTRY",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        items(users, key = { it.id }) { user ->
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
                            text = "UID: ${user.id}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Secure Token: ${user.deviceToken.take(16)}...",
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
    }
}

@Composable
fun AdminRouterTab(
    viewModel: MainViewModel,
    sourceEmail: String,
    onSourceChange: (String) -> Unit,
    destinationEmail: String,
    onDestinationChange: (String) -> Unit,
    rules: List<Pair<String, String>>,
    onAddRule: () -> Unit,
    onDeleteRule: (Int) -> Unit
) {
    val context = LocalContext.current
    var adminTransferEmail by remember { mutableStateOf("") }
    var adminTransferTargetUsername by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Form to transfer ANY mailbox as Admin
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
                    text = "As administrator, you can transfer ownership of ANY temporary mailbox to ANY registered user by entering their username.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = adminTransferEmail,
                    onValueChange = { adminTransferEmail = it },
                    label = { Text("Source Email Address") },
                    placeholder = { Text("e.g. hello@hx.favglobal.in") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = adminTransferTargetUsername,
                    onValueChange = { adminTransferTargetUsername = it },
                    label = { Text("Recipient Account Username") },
                    placeholder = { Text("e.g. JohnDoe") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        val email = adminTransferEmail.trim()
                        val targetUser = adminTransferTargetUsername.trim()
                        if (email.isNotEmpty() && targetUser.isNotEmpty()) {
                            viewModel.transferInboxByAddress(
                                emailAddress = email,
                                targetUsername = targetUser,
                                onSuccess = {
                                    adminTransferEmail = ""
                                    adminTransferTargetUsername = ""
                                    Toast.makeText(context, "Admin Transfer Completed Successfully!", Toast.LENGTH_SHORT).show()
                                },
                                onError = { error ->
                                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                                }
                            )
                        } else {
                            Toast.makeText(context, "Please fill in all transfer fields", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ForwardToInbox, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Execute Overwrite Transfer", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Form to add a new redirection rule
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "DEFINE REDIRECTION RULE",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                OutlinedTextField(
                    value = sourceEmail,
                    onValueChange = onSourceChange,
                    label = { Text("Source Temporary Address") },
                    placeholder = { Text("deals@tempmail.io") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = destinationEmail,
                    onValueChange = onDestinationChange,
                    label = { Text("Redirection Destination") },
                    placeholder = { Text("backup@gmail.com") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = onAddRule,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Route, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Register Redirection Route", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Active Redirection Rules
        Text(
            text = "ACTIVE REDIRECTION PATHS (${rules.size})",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        rules.forEachIndexed { index, rule ->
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
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapCalls,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = rule.first,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Default.ArrowDownward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = rule.second,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(onClick = { onDeleteRule(index) }) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete Route",
                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AdminMetricsTab(
    activeInboxes: Int,
    totalMessages: Int,
    memoryUsageBytes: Long
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "SYSTEM PERFORMANCE REAL-TIME PLOTS",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Custom metrics cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("ACTIVE INBOXES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$activeInboxes", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                }
            }
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("TOTAL MESSAGES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$totalMessages", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // Live Performance Chart (Custom vector render on canvas)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.15f), RoundedCornerShape(28.dp)),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "System Thread Cache Statistics (%)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                // Custom Canvas drawing for a visual bar chart!
                val primaryColor = MaterialTheme.colorScheme.primary
                val secondaryColor = MaterialTheme.colorScheme.secondary
                val accentColor = MaterialTheme.colorScheme.tertiary
                
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                ) {
                    val canvasWidth = size.width
                    val canvasHeight = size.height
                    
                    // Draw grid lines
                    val gridLines = 4
                    for (i in 0..gridLines) {
                        val y = canvasHeight * i / gridLines
                        drawLine(
                            color = Color.Gray.copy(alpha = 0.15f),
                            start = Offset(0f, y),
                            end = Offset(canvasWidth, y),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    // Bar configurations
                    val barWidth = 40.dp.toPx()
                    val barSpacing = (canvasWidth - (barWidth * 3)) / 4
                    
                    val percentages = listOf(0.75f, 0.45f, 0.85f)
                    val colors = listOf(primaryColor, secondaryColor, accentColor)
                    
                    for (i in 0..2) {
                        val barHeight = canvasHeight * percentages[i]
                        val x = barSpacing + (i * (barWidth + barSpacing))
                        val y = canvasHeight - barHeight
                        
                        drawRect(
                            color = colors[i],
                            topLeft = Offset(x, y),
                            size = Size(barWidth, barHeight)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Chart Legend Labels
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(10.dp).background(primaryColor))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Active Inboxes (75%)", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(10.dp).background(secondaryColor))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Routing Cap (45%)", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(10.dp).background(accentColor))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Memory (85%)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
