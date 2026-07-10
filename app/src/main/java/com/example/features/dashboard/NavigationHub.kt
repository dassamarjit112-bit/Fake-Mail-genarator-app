package com.example.features.dashboard
 
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import com.example.features.MainViewModel
import com.example.features.account.AccountScreen
import com.example.features.inboxes.MailsScreen
import com.example.features.messages.MessagesScreen
import com.example.features.login.LoginScreen
import com.example.core.utils.AppSoundPlayer

@Composable
fun NavigationHub(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val activeUser by viewModel.activeUser.collectAsState()
    val isAuthChecking by viewModel.isAuthChecking.collectAsState()
    val selectedIndex by viewModel.currentTabIndex.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()

    if (!isOnline) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(80.dp)
                )
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Connect to the Internet first",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Black,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "This application requires an active internet connection. Please connect to the internet first.",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else if (isAuthChecking) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp)
            )
        }
    } else if (activeUser == null) {
        LoginScreen(
            viewModel = viewModel,
            modifier = modifier
        )
    } else {
        Scaffold(
            bottomBar = {
                NavigationBar(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .testTag("bottom_nav_bar")
                ) {
                    NavigationBarItem(
                        selected = selectedIndex == 0,
                        onClick = {
                            if (selectedIndex != 0) {
                                viewModel.setCurrentTabIndex(0)
                                AppSoundPlayer.playTap()
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (selectedIndex == 0) Icons.Default.Mail else Icons.Outlined.MailOutline,
                                contentDescription = "Mails"
                            )
                        },
                        label = { Text("Mails") },
                        modifier = Modifier.testTag("mails_tab_nav")
                    )

                    NavigationBarItem(
                        selected = selectedIndex == 1,
                        onClick = {
                            if (selectedIndex != 1) {
                                viewModel.setCurrentTabIndex(1)
                                AppSoundPlayer.playTap()
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (selectedIndex == 1) Icons.Default.Forum else Icons.Outlined.Forum,
                                contentDescription = "Messages"
                            )
                        },
                        label = { Text("Messages") },
                        modifier = Modifier.testTag("messages_tab_nav")
                    )

                    NavigationBarItem(
                        selected = selectedIndex == 2,
                        onClick = {
                            if (selectedIndex != 2) {
                                viewModel.setCurrentTabIndex(2)
                                AppSoundPlayer.playTap()
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (selectedIndex == 2) Icons.Default.ManageAccounts else Icons.Outlined.ManageAccounts,
                                contentDescription = "Account"
                            )
                        },
                        label = { Text("Account") },
                        modifier = Modifier.testTag("account_tab_nav")
                    )
                }
            },
            modifier = modifier
        ) { innerPadding ->
            AnimatedContent(
                targetState = selectedIndex,
                transitionSpec = {
                    val isNext = targetState > initialState
                    if (isNext) {
                        (slideInHorizontally { width -> (width * 0.15f).toInt() } + fadeIn()) togetherWith
                                (slideOutHorizontally { width -> -(width * 0.15f).toInt() } + fadeOut())
                    } else {
                        (slideInHorizontally { width -> -(width * 0.15f).toInt() } + fadeIn()) togetherWith
                                (slideOutHorizontally { width -> (width * 0.15f).toInt() } + fadeOut())
                    }
                },
                label = "ScreenTransitions",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) { index ->
                when (index) {
                    0 -> MailsScreen(viewModel = viewModel)
                    1 -> MessagesScreen(viewModel = viewModel)
                    2 -> AccountScreen(viewModel = viewModel)
                }
            }
        }
    }
}

