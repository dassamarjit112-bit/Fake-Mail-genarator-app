package com.example.features.login

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.core.utils.AppSoundPlayer
import com.example.features.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    // Screen Modes: "login", "register", "forgot"
    var screenMode by remember { mutableStateOf("login") }

    // Text inputs
    var loginIdentifier by remember { mutableStateOf("") } // Can be username or email
    var loginPassword by remember { mutableStateOf("") }
    var registerEmail by remember { mutableStateOf("") }
    var registerUsername by remember { mutableStateOf("") }
    var registerPassword by remember { mutableStateOf("") }
    var registerOtp by remember { mutableStateOf("") }
    var forgotEmail by remember { mutableStateOf("") }
    var forgotNewPassword by remember { mutableStateOf("") }
    var forgotOtpCode by remember { mutableStateOf("") }
    var isForgotOtpSent by remember { mutableStateOf(false) }

    // UI flags
    var isPasswordVisible by remember { mutableStateOf(false) }
    var isOtpSent by remember { mutableStateOf(false) }
    var isWorking by remember { mutableStateOf(false) }
    var showGoogleWebView by remember { mutableStateOf(false) }
    var isWebViewRegister by remember { mutableStateOf(false) }
    var showGoogleRedirectHelperDialog by remember { mutableStateOf(false) }
    var manualRedirectUrl by remember { mutableStateOf("") }

    // Resend OTP countdown timer
    var countdownTime by remember { mutableStateOf(0) }
    var showNoCredentialDialog by remember { mutableStateOf(false) }
    var showDevConsoleDialog by remember { mutableStateOf(false) }

    val config by viewModel.supabaseConfig.collectAsState()

    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (showGoogleRedirectHelperDialog) {
                    try {
                        val clipText = clipboardManager.getText()?.text ?: ""
                        if (clipText.isNotBlank() && clipText.contains("access_token=") && (clipText.contains("localhost") || clipText.contains("supabase-mail"))) {
                            manualRedirectUrl = clipText
                            Toast.makeText(context, "Redirect URL detected from clipboard!", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        // Ignore clipboard errors
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.oauthResultFlow.collect { result ->
            isWorking = false
            showGoogleRedirectHelperDialog = false
            result.fold(
                onSuccess = { user ->
                    AppSoundPlayer.playSuccess()
                    Toast.makeText(context, "Welcome back, ${user.username}!", Toast.LENGTH_LONG).show()
                },
                onFailure = { err ->
                    AppSoundPlayer.playDelete()
                    Toast.makeText(context, "Google Auth Failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    fun triggerGoogleAuth(isRegister: Boolean) {
        val webClientId = if (config.googleClientId.isNotBlank()) config.googleClientId else "1069473525766-41ph37euchuq5accjc0j5pd6jebu2lam.apps.googleusercontent.com"
        val credentialManager = androidx.credentials.CredentialManager.create(context)
        
        val googleIdOption = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = androidx.credentials.GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        isWorking = true
        coroutineScope.launch {
            try {
                android.util.Log.i("GoogleAuth", "Starting native Google Sign-In sheet with ID: $webClientId")
                val result = credentialManager.getCredential(
                    context = context,
                    request = request
                )
                
                val credential = result.credential
                if (credential is androidx.credentials.CustomCredential && 
                    credential.type == com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleIdTokenCredential = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(credential.data)
                    val idToken = googleIdTokenCredential.idToken
                    
                    viewModel.loginWithGoogleIdToken(
                        idToken = idToken,
                        isRegisterOnly = isRegister,
                        isLoginOnly = !isRegister
                    ) { authResult ->
                        isWorking = false
                        authResult.fold(
                            onSuccess = { user ->
                                AppSoundPlayer.playSuccess()
                                Toast.makeText(context, "Welcome back, ${user.username}!", Toast.LENGTH_LONG).show()
                            },
                            onFailure = { err ->
                                AppSoundPlayer.playDelete()
                                Toast.makeText(context, "Google Auth Failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                            }
                        )
                    }
                } else {
                    isWorking = false
                    Toast.makeText(context, "Unsupported credential type: ${credential.type}", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                val errMsg = e.localizedMessage ?: ""
                android.util.Log.e("GoogleAuth", "Google Sign-In native sheet failed: $errMsg", e)
                
                if (e is androidx.credentials.exceptions.GetCredentialCancellationException || 
                    errMsg.contains("CancellationException", ignoreCase = true) || 
                    errMsg.contains("cancelled", ignoreCase = true)) {
                    isWorking = false
                    Toast.makeText(context, "Google Sign-In cancelled", Toast.LENGTH_SHORT).show()
                } else {
                    // Automatically transition to Google Web Sign-In Fallback seamlessly
                    android.util.Log.i("GoogleAuth", "Transitioning to system browser sign-in fallback...")
                    Toast.makeText(context, "Opening browser sign-in fallback...", Toast.LENGTH_LONG).show()
                    
                    viewModel.setOAuthIsRegister(isRegister)
                    val authUrl = "${if (config.url.endsWith("/")) config.url else "${config.url}/"}auth/v1/authorize?provider=google&redirect_to=supabase-mail://callback"
                    manualRedirectUrl = ""
                    showGoogleRedirectHelperDialog = true
                    try {
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(authUrl)).apply {
                            addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    } catch (browserError: Exception) {
                        isWorking = false
                        showGoogleRedirectHelperDialog = false
                        Toast.makeText(context, "Failed to open browser fallback: ${browserError.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    if (showGoogleRedirectHelperDialog) {
        AlertDialog(
            onDismissRequest = {
                showGoogleRedirectHelperDialog = false
                isWorking = false
            },
            icon = {
                Icon(
                    imageVector = Icons.Default.Launch,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "Google Sign-In Active",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "We have opened Google in your browser so you can select your account securely.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "How to finish login:",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "1. Choose your account in the browser.\n" +
                                       "2. If it stops on 'localhost' or says 'site can't be reached', copy the URL from Chrome's address bar.\n" +
                                       "3. Return here, paste the URL below (or it may auto-paste), and click Complete.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                lineHeight = 16.sp
                            )
                        }
                    }
                    
                    OutlinedTextField(
                        value = manualRedirectUrl,
                        onValueChange = { manualRedirectUrl = it },
                        label = { Text("Paste Redirect URL here") },
                        placeholder = { Text("http://localhost:3000/#access_token=...") },
                        singleLine = false,
                        maxLines = 4,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            if (manualRedirectUrl.isNotBlank()) {
                                IconButton(onClick = { manualRedirectUrl = "" }) {
                                    Icon(imageVector = Icons.Default.Clear, contentDescription = "Clear")
                                }
                            }
                        }
                    )

                    Button(
                        onClick = {
                            try {
                                val clipboardText = clipboardManager.getText()?.text ?: ""
                                if (clipboardText.isNotBlank() && clipboardText.contains("access_token=")) {
                                    manualRedirectUrl = clipboardText
                                    Toast.makeText(context, "URL pasted from clipboard!", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "No login URL found in clipboard", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(context, "Failed to read clipboard", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Get from Clipboard", fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val url = manualRedirectUrl.trim()
                        if (url.isBlank()) {
                            Toast.makeText(context, "Please paste the redirect URL first", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        
                        // Parse access token
                        var accessToken = ""
                        val fragment = url.substringAfter("#", "")
                        if (fragment.isNotBlank()) {
                            val params = fragment.split("&").associate {
                                val parts = it.split("=")
                                if (parts.size >= 2) parts[0] to parts[1] else "" to ""
                            }
                            accessToken = params["access_token"] ?: ""
                        }
                        
                        if (accessToken.isBlank() && url.contains("access_token=")) {
                            // Try parsing query param
                            val queryParams = url.substringAfter("?", "")
                            if (queryParams.isNotBlank()) {
                                val params = queryParams.split("&").associate {
                                    val parts = it.split("=")
                                    if (parts.size >= 2) parts[0] to parts[1] else "" to ""
                                }
                                accessToken = params["access_token"] ?: ""
                            }
                        }
                        
                        if (accessToken.isNotBlank()) {
                            isWorking = true
                            viewModel.handleOAuthAccessToken(accessToken)
                        } else {
                            Toast.makeText(context, "Invalid redirect URL format. Could not find access_token.", Toast.LENGTH_LONG).show()
                        }
                    },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Complete Sign-In", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showGoogleRedirectHelperDialog = false
                        isWorking = false
                    }
                ) {
                    Text("Cancel", fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    if (showNoCredentialDialog) {
        val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
        val currentPackageName = context.packageName
        val verifiedSha1 = "BC:1F:91:1A:B3:58:43:2A:3A:61:6E:C7:AD:39:92:30:0B:AD:35:47"
        val dynamicSha1 = getAppSignaturesSHA1(context)
        val finalSha1 = if (dynamicSha1.isNotBlank() && !dynamicSha1.contains("Error") && !dynamicSha1.contains("No signature")) dynamicSha1 else verifiedSha1

        AlertDialog(
            onDismissRequest = { showNoCredentialDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "Google Sign-In Account Setup Required",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "To allow the device's Google accounts to be detected and utilized for Google Sign-In, the app's real SHA-1 fingerprint and Package Name must be registered in your Google Developer Console.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    
                    Text(
                        text = "Step-by-Step Google Console Setup:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    
                    Text(
                        text = "1. Open Google Cloud Developer Console.\n" +
                               "2. Go to APIs & Services > Credentials.\n" +
                               "3. Click '+ CREATE CREDENTIALS' > 'OAuth client ID'.\n" +
                               "4. Select 'Android' as Application Type.\n" +
                               "5. Enter the exact Package Name and SHA-1 below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )

                    Text(
                        text = "Copy App Registration Details:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Package Name (Application ID):",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(currentPackageName))
                                            Toast.makeText(context, "Copied Package Name", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(36.dp) // Maintain accessible touch targets
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copy Package Name",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Text(
                                    text = currentPackageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            )

                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Real SHA-1 Fingerprint:",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(finalSha1))
                                            Toast.makeText(context, "Copied SHA-1 Fingerprint", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copy SHA-1 Fingerprint",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Text(
                                    text = finalSha1,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNoCredentialDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text("OK", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNoCredentialDialog = false
                        triggerGoogleAuth(isRegister = (screenMode == "register"))
                    }
                ) {
                    Text("Sign In with Browser", fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showDevConsoleDialog) {
        val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
        val currentPackageName = context.packageName
        val verifiedSha1 = "BC:1F:91:1A:B3:58:43:2A:3A:61:6E:C7:AD:39:92:30:0B:AD:35:47"
        val dynamicSha1 = getAppSignaturesSHA1(context)
        val finalSha1 = if (dynamicSha1.isNotBlank() && !dynamicSha1.contains("Error") && !dynamicSha1.contains("No signature")) dynamicSha1 else verifiedSha1

        AlertDialog(
            onDismissRequest = { showDevConsoleDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = "Google Sign-In Configuration Required",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "The Google Sign-In service is not configured correctly for this application in your Google Cloud Console.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    
                    Text(
                        text = "Google Console Configuration Steps:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    
                    Text(
                        text = "1. Open Google Cloud Developer Console.\n" +
                               "2. Go to APIs & Services > Credentials.\n" +
                               "3. Click '+ CREATE CREDENTIALS' > 'OAuth client ID'.\n" +
                               "4. Select 'Android' as Application Type.\n" +
                               "5. Enter the exact Package Name and SHA-1 below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )

                    Text(
                        text = "Copy App Registration Details:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Package Name (Application ID):",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(currentPackageName))
                                            Toast.makeText(context, "Copied Package Name", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copy Package Name",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Text(
                                    text = currentPackageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            )

                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Real SHA-1 Fingerprint:",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(finalSha1))
                                            Toast.makeText(context, "Copied SHA-1 Fingerprint", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "Copy SHA-1 Fingerprint",
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Text(
                                    text = finalSha1,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDevConsoleDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text("OK", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDevConsoleDialog = false
                        triggerGoogleAuth(isRegister = (screenMode == "register"))
                    }
                ) {
                    Text("Sign In with Browser", fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showGoogleWebView) {
        GoogleWebViewDialog(
            supabaseUrl = config.url,
            onDismiss = { showGoogleWebView = false },
            onTokenReceived = { token ->
                isWorking = true
                viewModel.loginWithSupabaseAccessToken(
                    accessToken = token,
                    isRegisterOnly = isWebViewRegister,
                    isLoginOnly = !isWebViewRegister
                ) { authResult ->
                    isWorking = false
                    authResult.fold(
                        onSuccess = { user ->
                            AppSoundPlayer.playSuccess()
                            Toast.makeText(context, "Welcome back, ${user.username}!", Toast.LENGTH_LONG).show()
                        },
                        onFailure = { err ->
                            AppSoundPlayer.playDelete()
                            Toast.makeText(context, "Google Auth Failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }
        )
    }

    // Launch countdown whenever countdownTime > 0
    LaunchedEffect(countdownTime) {
        if (countdownTime > 0) {
            delay(1000L)
            countdownTime -= 1
        }
    }

    // List of premium, cool sci-fi username components
    val prefixes = listOf("Quantum", "Cyber", "Aero", "Luna", "Nova", "Vortex", "Sleek", "Echo", "Pulse", "Shadow", "Stellar", "Cosmic")
    val suffixes = listOf("Spectre", "Rider", "Nexus", "Drifter", "Ghost", "Ninja", "Knight", "Sentry", "Maverick", "Titan", "Alpha", "Apex")

    fun generateCoolUsername(): String {
        val pref = prefixes.random()
        val suff = suffixes.random()
        val num = (100..999).random()
        return "$pref$suff$num"
    }

    // Helper functions
    fun triggerSendOtp(emailAddress: String) {
        if (emailAddress.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(emailAddress).matches()) {
            AppSoundPlayer.playDelete()
            Toast.makeText(context, "Please enter a valid email address", Toast.LENGTH_SHORT).show()
            return
        }

        isWorking = true
        viewModel.sendOtp(emailAddress) { result ->
            isWorking = false
            result.fold(
                onSuccess = { otp ->
                    AppSoundPlayer.playSuccess()
                    isOtpSent = true
                    countdownTime = 60
                    Toast.makeText(context, "Verification code sent to your email!\n(Check spam folder if message not found)", Toast.LENGTH_LONG).show()
                },
                onFailure = { err ->
                    AppSoundPlayer.playDelete()
                    Toast.makeText(context, getFriendlyErrorMessage(err.localizedMessage), Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.15f)
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Upper Theme Switcher (Corner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            val isDark by viewModel.isDarkMode.collectAsState()
            IconButton(
                onClick = {
                    AppSoundPlayer.playTap()
                    viewModel.toggleDarkMode()
                },
                modifier = Modifier
                    .size(44.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.12f), CircleShape)
            ) {
                Icon(
                    imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = "Toggle Dark Mode",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(modifier = Modifier.height(30.dp))

            // Brand/Logo Header
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary
                            )
                        )
                    )
                    .border(2.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f), RoundedCornerShape(26.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.MailOutline,
                    contentDescription = "App Logo",
                    tint = Color.White,
                    modifier = Modifier.size(44.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Header titles with AnimatedContent for seamless premium transitions
            AnimatedContent(
                targetState = screenMode,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut()
                },
                label = "HeaderTransition"
            ) { mode ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when (mode) {
                        "login" -> {
                            Text(
                                text = "Welcome Back",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Login with username or email to access your secure temporary mailboxes",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                        "register" -> {
                            Text(
                                text = "Create Account",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Register to claim and transfer customized addresses instantly",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                        "forgot" -> {
                            Text(
                                text = "Reset Password",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Set a new login password for your registered email address",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(30.dp))

            // Dynamic Card Block with thick premium glassmorphic border
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.15f),
                            RoundedCornerShape(28.dp)
                        )
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    AnimatedContent(
                        targetState = screenMode,
                        transitionSpec = {
                            fadeIn() togetherWith fadeOut()
                        },
                        label = "FormTransition"
                    ) { mode ->
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            when (mode) {
                                "login" -> {
                                    // EMAIL / USERNAME
                                    OutlinedTextField(
                                        value = loginIdentifier,
                                        onValueChange = { loginIdentifier = it },
                                        label = { Text("Email or Username") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Email,
                                            imeAction = ImeAction.Next
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("login_identifier")
                                    )

                                    // PASSWORD
                                    OutlinedTextField(
                                        value = loginPassword,
                                        onValueChange = { loginPassword = it },
                                        label = { Text("Password") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Lock,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        trailingIcon = {
                                            IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                                Icon(
                                                    imageVector = if (isPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                                    contentDescription = "Toggle password visibility"
                                                )
                                            }
                                        },
                                        visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Password,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { focusManager.clearFocus() }
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("login_password")
                                    )

                                    // FORGOT PASSWORD
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        Text(
                                            text = "Forgot Password?",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clickable {
                                                    AppSoundPlayer.playTap()
                                                    screenMode = "forgot"
                                                }
                                                .padding(vertical = 4.dp)
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // ACTIONS
                                    Button(
                                        onClick = {
                                            if (loginIdentifier.isBlank() || loginPassword.isBlank()) {
                                                AppSoundPlayer.playDelete()
                                                Toast.makeText(context, "Please enter your credentials", Toast.LENGTH_SHORT).show()
                                                return@Button
                                            }
                                            isWorking = true
                                            viewModel.loginWithPassword(loginIdentifier, loginPassword) { result ->
                                                isWorking = false
                                                result.fold(
                                                    onSuccess = { user ->
                                                        AppSoundPlayer.playSuccess()
                                                        Toast.makeText(context, "Welcome back, ${user.username}!", Toast.LENGTH_SHORT).show()
                                                    },
                                                    onFailure = { err ->
                                                        AppSoundPlayer.playDelete()
                                                        Toast.makeText(context, getFriendlyErrorMessage(err.localizedMessage ?: "Login failed"), Toast.LENGTH_LONG).show()
                                                    }
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(52.dp)
                                            .testTag("login_button"),
                                        shape = RoundedCornerShape(16.dp),
                                        enabled = !isWorking
                                    ) {
                                        if (isWorking) {
                                            CircularProgressIndicator(
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        } else {
                                            Text(
                                                "Secure Log In",
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                                        Text(
                                            text = "OR",
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        )
                                        HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                                    }

                                    Spacer(modifier = Modifier.height(16.dp))

                                    val googleInteractionSource = remember { MutableInteractionSource() }
                                    val isGooglePressed by googleInteractionSource.collectIsPressedAsState()
                                    val googleScale by animateFloatAsState(
                                        targetValue = if (isGooglePressed) 0.96f else 1f,
                                        animationSpec = tween(durationMillis = 100),
                                        label = "GoogleScale"
                                    )

                                    Surface(
                                        onClick = { triggerGoogleAuth(isRegister = false) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(54.dp)
                                            .scale(googleScale)
                                            .border(
                                                width = 1.5.dp,
                                                brush = Brush.linearGradient(
                                                    colors = listOf(
                                                        Color(0xFF4285F4),
                                                        Color(0xFFEA4335),
                                                        Color(0xFFFBBC05),
                                                        Color(0xFF34A853)
                                                    )
                                                ),
                                                shape = RoundedCornerShape(16.dp)
                                            )
                                            .testTag("google_login_button"),
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        tonalElevation = 2.dp,
                                        shadowElevation = if (isGooglePressed) 1.dp else 4.dp,
                                        interactionSource = googleInteractionSource,
                                        enabled = !isWorking
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxSize(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Image(
                                                painter = painterResource(id = R.drawable.ic_google_logo),
                                                contentDescription = "Google Logo",
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = "Sign In with Google",
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                                "register" -> {
                                    // EMAIL
                                    OutlinedTextField(
                                        value = registerEmail,
                                        onValueChange = { registerEmail = it },
                                        label = { Text("Email Address") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Email,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        singleLine = true,
                                        enabled = !isOtpSent && !isWorking,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Email,
                                            imeAction = ImeAction.Next
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("register_email")
                                    )

                                    // USERNAME (With cool randomize generator button)
                                    OutlinedTextField(
                                        value = registerUsername,
                                        onValueChange = { registerUsername = it },
                                        label = { Text("Username") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        trailingIcon = {
                                            IconButton(
                                                onClick = {
                                                    AppSoundPlayer.playSuccess()
                                                    registerUsername = generateCoolUsername()
                                                },
                                                enabled = !isOtpSent && !isWorking
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Autorenew,
                                                    contentDescription = "Auto Generate Username",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        },
                                        singleLine = true,
                                        enabled = !isOtpSent && !isWorking,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Text,
                                            imeAction = ImeAction.Next
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("register_username")
                                    )

                                    if (!isOtpSent) {
                                        Button(
                                            onClick = { triggerSendOtp(registerEmail) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("send_code_button"),
                                            shape = RoundedCornerShape(16.dp),
                                            enabled = registerEmail.isNotBlank() && registerUsername.isNotBlank() && !isWorking
                                        ) {
                                            if (isWorking) {
                                                CircularProgressIndicator(
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            } else {
                                                Text(
                                                    "Request OTP Code",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(16.dp))

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                                            Text(
                                                text = "OR",
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                            )
                                            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                                        }

                                        Spacer(modifier = Modifier.height(16.dp))

                                        val googleRegInteractionSource = remember { MutableInteractionSource() }
                                        val isGoogleRegPressed by googleRegInteractionSource.collectIsPressedAsState()
                                        val googleRegScale by animateFloatAsState(
                                            targetValue = if (isGoogleRegPressed) 0.96f else 1f,
                                            animationSpec = tween(durationMillis = 100),
                                            label = "GoogleRegScale"
                                        )

                                        Surface(
                                            onClick = { triggerGoogleAuth(isRegister = true) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(54.dp)
                                                .scale(googleRegScale)
                                                .border(
                                                    width = 1.5.dp,
                                                    brush = Brush.linearGradient(
                                                        colors = listOf(
                                                            Color(0xFF4285F4),
                                                            Color(0xFFEA4335),
                                                            Color(0xFFFBBC05),
                                                            Color(0xFF34A853)
                                                        )
                                                    ),
                                                    shape = RoundedCornerShape(16.dp)
                                                )
                                                .testTag("google_register_button"),
                                            shape = RoundedCornerShape(16.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            tonalElevation = 2.dp,
                                            shadowElevation = if (isGoogleRegPressed) 1.dp else 4.dp,
                                            interactionSource = googleRegInteractionSource,
                                            enabled = !isWorking
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxSize(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                Image(
                                                    painter = painterResource(id = R.drawable.ic_google_logo),
                                                    contentDescription = "Google Logo",
                                                    modifier = Modifier.size(24.dp)
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Text(
                                                    text = "Sign Up with Google",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    } else {
                                        // OTP CODE FIELD
                                        OutlinedTextField(
                                            value = registerOtp,
                                            onValueChange = { registerOtp = it },
                                            label = { Text("OTP Code") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Lock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Next
                                            ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth().testTag("register_otp")
                                        )

                                        // PASSWORD FIELD
                                        OutlinedTextField(
                                            value = registerPassword,
                                            onValueChange = { registerPassword = it },
                                            label = { Text("Password") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Lock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            },
                                            trailingIcon = {
                                                IconButton(onClick = { isPasswordVisible = !isPasswordVisible }) {
                                                    Icon(
                                                        imageVector = if (isPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                                        contentDescription = "Toggle password visibility"
                                                    )
                                                }
                                            },
                                            visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Password,
                                                imeAction = ImeAction.Done
                                            ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth().testTag("register_password")
                                        )

                                        // Countdown & resend timer
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (countdownTime > 0) {
                                                Text(
                                                    text = "Resend code in ${countdownTime}s",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            } else {
                                                Text(
                                                    text = "Resend Code",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier
                                                        .clickable {
                                                            triggerSendOtp(registerEmail)
                                                        }
                                                        .padding(vertical = 4.dp)
                                                )
                                            }

                                            Text(
                                                text = "Change Email",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clickable {
                                                        AppSoundPlayer.playTap()
                                                        isOtpSent = false
                                                        registerOtp = ""
                                                    }
                                                    .padding(vertical = 4.dp)
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        // SUBMIT REGISTER
                                        Button(
                                            onClick = {
                                                if (registerOtp.isBlank() || registerPassword.isBlank()) {
                                                    AppSoundPlayer.playDelete()
                                                    Toast.makeText(context, "Please fill in all verification fields", Toast.LENGTH_SHORT).show()
                                                    return@Button
                                                }
                                                isWorking = true
                                                viewModel.registerUser(
                                                    email = registerEmail,
                                                    username = registerUsername,
                                                    password = registerPassword,
                                                    otpCode = registerOtp
                                                ) { result ->
                                                    isWorking = false
                                                    result.fold(
                                                        onSuccess = { user ->
                                                            AppSoundPlayer.playSuccess()
                                                            Toast.makeText(context, "Registration Successful! Welcome, ${user.username}", Toast.LENGTH_LONG).show()
                                                        },
                                                        onFailure = { err ->
                                                            AppSoundPlayer.playDelete()
                                                            Toast.makeText(context, "Registration Failed: " + getFriendlyErrorMessage(err.localizedMessage), Toast.LENGTH_LONG).show()
                                                        }
                                                    )
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("submit_register_button"),
                                            shape = RoundedCornerShape(16.dp),
                                            enabled = !isWorking
                                        ) {
                                            if (isWorking) {
                                                CircularProgressIndicator(
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            } else {
                                                Text(
                                                    "Verify & Complete Registration",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                            }
                                        }
                                    }
                                }
                                "forgot" -> {
                                    // FORGOT EMAIL
                                    OutlinedTextField(
                                        value = forgotEmail,
                                        onValueChange = { forgotEmail = it },
                                        label = { Text("Registered Email Address") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Email,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        singleLine = true,
                                        enabled = !isForgotOtpSent,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Email,
                                            imeAction = ImeAction.Next
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth().testTag("forgot_email")
                                    )

                                    if (!isForgotOtpSent) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Button(
                                            onClick = {
                                                if (forgotEmail.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(forgotEmail).matches()) {
                                                    AppSoundPlayer.playDelete()
                                                    Toast.makeText(context, "Please enter a valid email address", Toast.LENGTH_SHORT).show()
                                                    return@Button
                                                }
                                                isWorking = true
                                                viewModel.sendOtp(forgotEmail) { result ->
                                                    isWorking = false
                                                    result.fold(
                                                        onSuccess = { otp ->
                                                            AppSoundPlayer.playSuccess()
                                                            isForgotOtpSent = true
                                                             Toast.makeText(context, "OTP verification code sent to your email! (Check spam folder if message not found)", Toast.LENGTH_LONG).show()
                                                        },
                                                        onFailure = { err ->
                                                            AppSoundPlayer.playDelete()
                                                            Toast.makeText(context, "Failed to send OTP: " + getFriendlyErrorMessage(err.localizedMessage), Toast.LENGTH_LONG).show()
                                                        }
                                                    )
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("send_forgot_otp_button"),
                                            shape = RoundedCornerShape(16.dp),
                                            enabled = !isWorking
                                        ) {
                                            if (isWorking) {
                                                CircularProgressIndicator(
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            } else {
                                                Text(
                                                    "Send Reset OTP",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                            }
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.height(12.dp))

                                        // OTP CODE INPUT
                                        OutlinedTextField(
                                            value = forgotOtpCode,
                                            onValueChange = { forgotOtpCode = it },
                                            label = { Text("Verification OTP Code") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.Key,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number,
                                                imeAction = ImeAction.Next
                                             ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth().testTag("forgot_otp_code")
                                        )

                                        Spacer(modifier = Modifier.height(12.dp))

                                        // NEW PASSWORD
                                        OutlinedTextField(
                                            value = forgotNewPassword,
                                            onValueChange = { forgotNewPassword = it },
                                            label = { Text("New Password") },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.Lock,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            },
                                            visualTransformation = PasswordVisualTransformation(),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Password,
                                                imeAction = ImeAction.Done
                                            ),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth().testTag("forgot_new_password")
                                        )

                                        Spacer(modifier = Modifier.height(16.dp))

                                        // ACTION RESET
                                        Button(
                                            onClick = {
                                                if (forgotEmail.isBlank() || forgotOtpCode.isBlank() || forgotNewPassword.isBlank()) {
                                                    AppSoundPlayer.playDelete()
                                                    Toast.makeText(context, "Please fill in all fields", Toast.LENGTH_SHORT).show()
                                                    return@Button
                                                }
                                                isWorking = true
                                                viewModel.resetPassword(forgotEmail, forgotOtpCode, forgotNewPassword) { resetResult ->
                                                    isWorking = false
                                                    resetResult.fold(
                                                        onSuccess = {
                                                            AppSoundPlayer.playSuccess()
                                                            Toast.makeText(context, "Password updated successfully! Please log in.", Toast.LENGTH_LONG).show()
                                                            screenMode = "login"
                                                            forgotEmail = ""
                                                            forgotOtpCode = ""
                                                            forgotNewPassword = ""
                                                            isForgotOtpSent = false
                                                        },
                                                        onFailure = { err ->
                                                            AppSoundPlayer.playDelete()
                                                            Toast.makeText(context, getFriendlyErrorMessage(err.localizedMessage ?: "Failed to reset password"), Toast.LENGTH_LONG).show()
                                                        }
                                                    )
                                                }
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("reset_password_button"),
                                            shape = RoundedCornerShape(16.dp),
                                            enabled = !isWorking
                                        ) {
                                            if (isWorking) {
                                                CircularProgressIndicator(
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            } else {
                                                Text(
                                                    "Reset & Update Password",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))
                                         
                                        // Resend / Change Email option
                                        TextButton(
                                            onClick = {
                                                isForgotOtpSent = false
                                                forgotOtpCode = ""
                                            },
                                            modifier = Modifier.align(Alignment.CenterHorizontally)
                                        ) {
                                            Text("Change Email or Resend OTP")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Lower Navigation Links
            AnimatedContent(
                targetState = screenMode,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut()
                },
                label = "NavigationLinks"
            ) { mode ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (mode) {
                        "login" -> {
                            Text(
                                text = "Don't have an account? ",
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Register",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                textDecoration = TextDecoration.Underline,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .clickable {
                                        AppSoundPlayer.playTap()
                                        screenMode = "register"
                                    }
                                    .padding(4.dp)
                            )
                        }
                        "register" -> {
                            Text(
                                text = "Already have an account? ",
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Log In",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                textDecoration = TextDecoration.Underline,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .clickable {
                                        AppSoundPlayer.playTap()
                                        screenMode = "login"
                                        isOtpSent = false
                                        registerOtp = ""
                                    }
                                    .padding(4.dp)
                            )
                        }
                        "forgot" -> {
                            Text(
                                text = "Remembered password? ",
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Back to Log In",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                textDecoration = TextDecoration.Underline,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .clickable {
                                        AppSoundPlayer.playTap()
                                        screenMode = "login"
                                    }
                                    .padding(4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(40.dp))
        }
    }
}

private fun getFriendlyErrorMessage(rawError: String?): String {
    if (rawError.isNullOrBlank()) return "An unexpected error occurred. Please try again."
    val lower = rawError.lowercase()
    return when {
        lower.contains("user_already_exists") || lower.contains("user already registered") || lower.contains("already registered") -> {
            "This email is already registered. Please log in or use another email."
        }
        lower.contains("invalid email") || lower.contains("email is invalid") -> {
            "Please enter a valid email address."
        }
        lower.contains("signup_disabled") -> {
            "New user registration is currently disabled. Please contact the administrator."
        }
        lower.contains("password should be") || lower.contains("password is too short") || lower.contains("weak password") -> {
            "Your password must be at least 6 characters long to keep your account secure."
        }
        lower.contains("invalid login credentials") || lower.contains("invalid_credentials") || lower.contains("incorrect password") -> {
            "The email/username or password you entered is incorrect. Please try again."
        }
        lower.contains("otp") && (lower.contains("invalid") || lower.contains("expired")) -> {
            "The verification code is incorrect or has expired. Please request a new code."
        }
        lower.contains("rate limit") || lower.contains("too many requests") -> {
            "We're receiving too many requests. Please wait a minute and try again."
        }
        lower.contains("network") || lower.contains("timeout") || lower.contains("connect") -> {
            "Network connection issues detected. Please check your internet connection."
        }
        else -> {
            try {
                if (rawError.startsWith("{") && rawError.endsWith("}")) {
                    val msgPattern = "\"msg\"\\s*:\\s*\"([^\"]+)\"".toRegex()
                    val messagePattern = "\"message\"\\s*:\\s*\"([^\"]+)\"".toRegex()
                    val errorDescPattern = "\"error_description\"\\s*:\\s*\"([^\"]+)\"".toRegex()
                    val match = msgPattern.find(rawError) 
                        ?: messagePattern.find(rawError) 
                        ?: errorDescPattern.find(rawError)
                    if (match != null) {
                        return getFriendlyErrorMessage(match.groupValues[1])
                    }
                }
            } catch (e: Exception) {
                // Ignore parse errors
            }
            rawError.replace(Regex("[{}\"\\[\\]]"), "").trim()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleWebViewDialog(
    supabaseUrl: String,
    onDismiss: () -> Unit,
    onTokenReceived: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("Sign In with Google", fontWeight = FontWeight.Bold) },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = "Close")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }
            ) { paddingValues ->
                var isLoading by remember { mutableStateOf(true) }
                
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { context ->
                            android.webkit.WebView(context).apply {
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    // Set clean mobile user agent so Google login pages don't block OAuth webviews
                                    userAgentString = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Mobile Safari/537.36"
                                }
                                
                                webViewClient = object : android.webkit.WebViewClient() {
                                    override fun onPageStarted(view: android.webkit.WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        isLoading = true
                                    }
                                    
                                    override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        isLoading = false
                                        
                                        url?.let { currentUrl ->
                                            if (currentUrl.contains("access_token=")) {
                                                val fragment = currentUrl.substringAfter("#", "")
                                                if (fragment.isNotBlank()) {
                                                    val params = fragment.split("&").associate {
                                                        val parts = it.split("=")
                                                        if (parts.size >= 2) parts[0] to parts[1] else "" to ""
                                                    }
                                                    val token = params["access_token"]
                                                    if (!token.isNullOrBlank()) {
                                                        onTokenReceived(token)
                                                        onDismiss()
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    
                                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                        val requestUrl = request?.url?.toString() ?: ""
                                        if (requestUrl.contains("access_token=")) {
                                            val fragment = requestUrl.substringAfter("#", "")
                                            if (fragment.isNotBlank()) {
                                                val params = fragment.split("&").associate {
                                                    val parts = it.split("=")
                                                    if (parts.size >= 2) parts[0] to parts[1] else "" to ""
                                                }
                                                val token = params["access_token"]
                                                if (!token.isNullOrBlank()) {
                                                    onTokenReceived(token)
                                                    onDismiss()
                                                    return true
                                                }
                                            }
                                        }
                                        return false
                                    }
                                }
                                
                                val authUrl = "${if (supabaseUrl.endsWith("/")) supabaseUrl else "$supabaseUrl/"}auth/v1/authorize?provider=google"
                                loadUrl(authUrl)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    
                    if (isLoading) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

fun getAppSignaturesSHA1(context: android.content.Context): String {
    return try {
        val packageManager = context.packageManager
        val packageName = context.packageName
        val signatures = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val packageInfo = packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            val packageInfo = packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            packageInfo.signatures
        }
        
        if (signatures != null && signatures.isNotEmpty()) {
            val md = java.security.MessageDigest.getInstance("SHA-1")
            val publicKey = md.digest(signatures[0].toByteArray())
            val hexString = StringBuilder()
            for (i in publicKey.indices) {
                val appendString = Integer.toHexString(0xFF and publicKey[i].toInt())
                if (appendString.length == 1) hexString.append("0")
                hexString.append(appendString)
                if (i < publicKey.size - 1) hexString.append(":")
            }
            hexString.toString().uppercase(java.util.Locale.US)
        } else {
            "No signature found"
        }
    } catch (e: Exception) {
        e.localizedMessage ?: "Error getting SHA-1"
    }
}




