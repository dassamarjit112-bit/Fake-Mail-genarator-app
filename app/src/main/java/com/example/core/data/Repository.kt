package com.example.core.data

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.example.BuildConfig
import com.example.core.network.SupabaseApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

class MailRepository(
    private val context: Context,
    private val database: AppDatabase
) {
    private val sharedPrefs = context.getSharedPreferences("temp_mail_prefs", Context.MODE_PRIVATE)
    private val userDao = database.userDao()
    private val inboxDao = database.inboxDao()
    private val messageDao = database.messageDao()
    private val supportMessageDao = database.supportMessageDao()

    // --- Helper functions for error reporting ---
    private suspend fun handleSupabaseError(code: Int, rawError: String) {
        val userFriendlyMessage = when (code) {
            404 -> "Supabase Sync Failed (404): Table or schema not found! Please open your Supabase SQL Editor and run the setup script from the Integration Guide."
            401, 403 -> "Supabase Sync Failed ($code): Unauthorized! Please check your URL, Anon Key, and Row Level Security (RLS) policies."
            409 -> "Supabase Sync Failed (409): Resource conflict! A user or inbox with this identifier already exists on the database."
            else -> "Supabase Sync Failed ($code): $rawError"
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, userFriendlyMessage, Toast.LENGTH_LONG).show()
        }
    }

    private suspend fun handleSupabaseException(e: Exception) {
        val errorMsg = e.localizedMessage ?: "Unknown connection error"
        Log.e("MailRepository", "Supabase Network Error: $errorMsg", e)
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "Network Error: Failed to connect to Supabase. Please check your URL, credentials, and internet connection.", Toast.LENGTH_LONG).show()
        }
    }


    // --- Core Flows ---
    val activeUserFlow: Flow<UserEntity?> = userDao.getActiveUserFlow()

    fun getInboxesForUser(userId: String): Flow<List<InboxEntity>> = inboxDao.getInboxesForUser(userId)

    fun getMessagesForInbox(inboxId: String): Flow<List<MessageEntity>> = messageDao.getMessagesForInbox(inboxId)

    fun getAllMessagesFlow(): Flow<List<MessageEntity>> = messageDao.getAllMessagesLocalFlow()

    // --- Configuration Accessors ---
    fun getSupabaseConfig(): SupabaseConfig {
        val url = sharedPrefs.getString("supabase_url", "https://vfjmgsprobnnbmkewrdx.supabase.co") ?: "https://vfjmgsprobnnbmkewrdx.supabase.co"
        val key = sharedPrefs.getString("supabase_anon_key", "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZmam1nc3Byb2JubmJta2V3cmR4Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODM2MzQxMzYsImV4cCI6MjA5OTIxMDEzNn0.VOaFDwCak_5Zpu7509i8JgFUMj_4RL4h1D2kUA4bLfo") ?: "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZmam1nc3Byb2JubmJta2V3cmR4Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODM2MzQxMzYsImV4cCI6MjA5OTIxMDEzNn0.VOaFDwCak_5Zpu7509i8JgFUMj_4RL4h1D2kUA4bLfo"
        val enabled = sharedPrefs.getBoolean("supabase_enabled", true)
        val savedGoogleClientId = sharedPrefs.getString("google_client_id", null)
        val googleClientId = if (!savedGoogleClientId.isNullOrBlank()) savedGoogleClientId else BuildConfig.GOOGLE_CLIENT_ID
        return SupabaseConfig(url, key, enabled, googleClientId)
    }

    suspend fun saveSupabaseConfig(url: String, key: String, enabled: Boolean, googleClientId: String = "") = withContext(Dispatchers.IO) {
        sharedPrefs.edit()
            .putString("supabase_url", url)
            .putString("supabase_anon_key", key)
            .putBoolean("supabase_enabled", enabled)
            .putString("google_client_id", googleClientId)
            .apply()
        
        // After configuration change, trigger user re-login to verify connection
        handleAutoLogin()
    }

    // --- Auto Login Identity Resolution ---
    suspend fun handleAutoLogin(): UserEntity? = withContext(Dispatchers.IO) {
        val localUser = userDao.getActiveUser()
        if (localUser != null) {
            val config = getSupabaseConfig()
            if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
                try {
                    val api = SupabaseApi.createService(config.url)
                    val remoteUsers = api.getUserById(
                        idFilter = "eq.${localUser.id}",
                        apiKey = config.anonKey,
                        authHeader = "Bearer ${config.anonKey}"
                    )
                    if (remoteUsers.isNotEmpty()) {
                        val remoteUser = remoteUsers.first()
                        userDao.insertUser(remoteUser)
                        return@withContext remoteUser
                    }
                } catch (e: Exception) {
                    Log.e("MailRepository", "Failed to sync user details on auto-login", e)
                }
            }
            return@withContext localUser
        }
        return@withContext null
    }

    // --- Profile Management Sync ---
    suspend fun syncUserProfile(userId: String) = withContext(Dispatchers.IO) {
        val localUser = userDao.getUserById(userId) ?: return@withContext
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteUsers = api.getUserById(
                    idFilter = "eq.${localUser.id}",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteUsers.isNotEmpty()) {
                    val remoteUser = remoteUsers.first()
                    val activeUser = userDao.getActiveUser()
                    if (activeUser != null && activeUser.id == remoteUser.id) {
                        userDao.replaceActiveUser(remoteUser)
                    }
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync user profile", e)
            }
        }
    }

    // --- Supabase Email OTP Login Flows ---
    suspend fun sendOtp(email: String): Result<String?> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val request = com.example.core.network.SupabaseOtpRequest(email = cleanEmail)
                val response = api.sendOtp(request, config.anonKey)
                
                if (response.isSuccessful) {
                    return@withContext Result.success(null) // Successfully sent real OTP
                } else {
                    val errorBody = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Supabase sendOtp failed: ${response.code()} $errorBody")
                    return@withContext Result.failure(Exception("Failed to send verification code. Supabase server returned code ${response.code()}"))
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during sendOtp", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Authentication requires a secure, live Supabase backend connection. Offline/demo OTP mode is disabled for security reasons."))
        }
    }

    suspend fun verifyOtp(email: String, code: String): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val request = com.example.core.network.SupabaseVerifyRequest(
                    email = cleanEmail,
                    token = code,
                    type = "email"
                )
                val response = api.verifyOtp(request, config.anonKey)
                
                if (response.isSuccessful) {
                    val authBody = response.body()
                    val userId = authBody?.user?.id ?: UUID.randomUUID().toString()
                    val user = getOrCreateUserForEmail(cleanEmail, userId)
                    return@withContext Result.success(user)
                } else {
                    val errorBody = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Supabase verifyOtp failed: ${response.code()} $errorBody")
                    return@withContext Result.failure(Exception("Verification Failed. Please check the OTP or SMTP configurations."))
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during verifyOtp", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Authentication requires a secure, live Supabase backend connection. Offline/demo OTP mode is disabled for security reasons."))
        }
    }

    suspend fun registerUser(
        email: String,
        username: String,
        password: String,
        otpCode: String
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val cleanUsername = username.trim()
        val config = getSupabaseConfig()

        // 0. Security & Uniqueness checks
        val localUserByUsername = userDao.getUserByUsername(cleanUsername)
        if (localUserByUsername != null && localUserByUsername.deviceToken != cleanEmail) {
            return@withContext Result.failure(Exception("Username already taken. Please choose another username."))
        }

        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                
                // Username is only considered taken if it belongs to a different email address!
                val usersByUsername = api.searchUsers(
                    usernameQuery = "eq.$cleanUsername",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (usersByUsername.any { it.deviceToken != cleanEmail }) {
                    return@withContext Result.failure(Exception("Username already taken. Please choose another username."))
                }
            } catch (e: Exception) {
                Log.w("MailRepository", "Uniqueness check on Supabase failed, continuing with fallback", e)
            }
        }

        var remoteUserId = UUID.randomUUID().toString()
        var accessToken: String? = null

        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)

                // 1. First, attempt standard password registration in Supabase Auth
                // Pass username AND device_token in metadata map to support postgresql triggers!
                val signUpReq = com.example.core.network.SupabasePasswordAuthRequest(
                    email = cleanEmail,
                    password = password,
                    data = mapOf(
                        "username" to cleanUsername,
                        "device_token" to cleanEmail
                    )
                )
                val signUpRes = api.signUpWithPassword(signUpReq, config.anonKey)

                if (signUpRes.isSuccessful) {
                    val authBody = signUpRes.body()
                    remoteUserId = authBody?.user?.id ?: remoteUserId
                    accessToken = authBody?.accessToken
                    Log.i("MailRepository", "signUpWithPassword successful! User ID: $remoteUserId")
                } else {
                    val errorBody = signUpRes.errorBody()?.string() ?: ""
                    Log.w("MailRepository", "signUpWithPassword returned non-success: ${signUpRes.code()} $errorBody")
                    
                    // Since sign up was not successful (e.g., user already exists in Auth),
                    // attempt to log in to get their real user ID and accessToken.
                    val loginRes = api.loginWithPassword(
                        grantType = "password",
                        request = signUpReq,
                        apiKey = config.anonKey
                    )
                    if (loginRes.isSuccessful) {
                        val authBody = loginRes.body()
                        remoteUserId = authBody?.user?.id ?: remoteUserId
                        accessToken = authBody?.accessToken
                        Log.i("MailRepository", "loginWithPassword successful during registration fallback! User ID: $remoteUserId")
                    } else {
                        val loginError = loginRes.errorBody()?.string() ?: ""
                        Log.w("MailRepository", "loginWithPassword also failed: ${loginRes.code()} $loginError")
                    }
                }

                // 2. If an OTP code is provided, verify it to confirm the signup
                if (otpCode.isNotBlank()) {
                    val verifyReq = com.example.core.network.SupabaseVerifyRequest(
                        email = cleanEmail,
                        token = otpCode,
                        type = "signup"
                    )
                    var verifyRes = api.verifyOtp(verifyReq, config.anonKey)

                    if (!verifyRes.isSuccessful) {
                        Log.w("MailRepository", "verifyOtp with type=signup failed, trying type=email")
                        val verifyReqEmail = verifyReq.copy(type = "email")
                        verifyRes = api.verifyOtp(verifyReqEmail, config.anonKey)
                    }

                    if (verifyRes.isSuccessful) {
                        val authBody = verifyRes.body()
                        remoteUserId = authBody?.user?.id ?: remoteUserId
                        accessToken = authBody?.accessToken
                        Log.i("MailRepository", "OTP verification successful! User ID: $remoteUserId")
                    } else {
                        val errorBody = verifyRes.errorBody()?.string() ?: ""
                        Log.e("MailRepository", "verifyOtp failed: ${verifyRes.code()} $errorBody")
                        return@withContext Result.failure(Exception("Verification Failed: $errorBody"))
                    }
                }

                // 3. If we obtained an access token from either step, ensure the user password is set/updated in Supabase Auth
                if (!accessToken.isNullOrBlank()) {
                    val updateRequest = com.example.core.network.SupabaseUpdateUserPasswordRequest(password = password)
                    val updateResponse = api.updateUserPassword(
                        request = updateRequest,
                        apiKey = config.anonKey,
                        authHeader = "Bearer $accessToken"
                    )
                    if (updateResponse.isSuccessful) {
                        Log.i("MailRepository", "Confirmed and synchronized user password in Supabase Auth")
                    } else {
                        val errorBody = updateResponse.errorBody()?.string() ?: ""
                        Log.e("MailRepository", "Failed to confirm password in Supabase Auth: ${updateResponse.code()} $errorBody")
                    }
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during registerUser on Supabase Auth", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("User registration requires a secure, live Supabase backend connection. Offline/demo OTP mode is disabled for security reasons."))
        }

        // 4. Create UserEntity with the final ID
        val userId = remoteUserId
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val timestamp = sdf.format(Date())
        val newUser = UserEntity(
            id = userId,
            deviceToken = cleanEmail, // Email stored in deviceToken
            username = cleanUsername,
            password = password, // Store password
            isAdmin = false,
            createdAt = timestamp
        )

        // Save locally
        userDao.replaceActiveUser(newUser) // Ensure clean session atomically

        // Save to Supabase public users table
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val response = api.createUser(
                    user = SupabaseUser.fromEntity(newUser),
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}",
                    prefer = "resolution=merge-duplicates,return=representation",
                    onConflict = "id"
                )
                if (response.isSuccessful) {
                    Log.i("MailRepository", "Successfully inserted user into Supabase public users table")
                } else {
                    val errorBody = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Failed to insert user into public table: ${response.code()} $errorBody")
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to insert user into public table on Supabase", e)
            }
        }

        return@withContext Result.success(newUser)
    }

    suspend fun loginWithPassword(
        identifier: String,
        password: String
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanIdentifier = identifier.trim().lowercase()
        val config = getSupabaseConfig()

        // 1. If Supabase is enabled, attempt Supabase Auth password login first
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)

                // Resolve identifier to email address first by querying the public users table.
                var resolvedEmail = cleanIdentifier
                var matchedUser: UserEntity? = null

                if (cleanIdentifier.contains("@")) {
                    // Email provided, query profile
                    try {
                        val remoteUsersByEmail = api.getUser(
                            deviceToken = "eq.$cleanIdentifier",
                            apiKey = config.anonKey,
                            authHeader = "Bearer ${config.anonKey}"
                        )
                        if (remoteUsersByEmail.isNotEmpty()) {
                            matchedUser = remoteUsersByEmail.first()
                        }
                    } catch (e: Exception) {
                        Log.w("MailRepository", "Lookup profile by email failed", e)
                    }
                } else {
                    // Username provided, lookup email
                    try {
                        val remoteUsersByUsername = api.searchUsers(
                            usernameQuery = "eq.$cleanIdentifier",
                            apiKey = config.anonKey,
                            authHeader = "Bearer ${config.anonKey}"
                        )
                        if (remoteUsersByUsername.isNotEmpty()) {
                            matchedUser = remoteUsersByUsername.first()
                            resolvedEmail = matchedUser.deviceToken ?: ""
                        }
                    } catch (e: Exception) {
                        Log.w("MailRepository", "Lookup profile by username failed", e)
                    }
                }

                // Perform password login using Supabase Auth
                val authRequest = com.example.core.network.SupabasePasswordAuthRequest(
                    email = resolvedEmail,
                    password = password
                )
                val authResponse = api.loginWithPassword(
                    grantType = "password",
                    request = authRequest,
                    apiKey = config.anonKey
                )

                if (authResponse.isSuccessful) {
                    val authBody = authResponse.body()
                    val authUser = authBody?.user
                    if (authUser != null) {
                        // Construct UserEntity
                        val finalUser = matchedUser ?: UserEntity(
                            id = authUser.id,
                            deviceToken = resolvedEmail,
                            username = resolvedEmail.substringBefore("@"),
                            password = password,
                            isAdmin = false,
                            createdAt = null
                        )

                        // Sync password locally
                        val userWithCorrectPassword = finalUser.copy(password = password)

                        userDao.replaceActiveUser(userWithCorrectPassword)

                        // Sync updated credentials back to public table
                        try {
                            api.createUser(
                                user = SupabaseUser.fromEntity(userWithCorrectPassword),
                                apiKey = config.anonKey,
                                authHeader = "Bearer ${config.anonKey}",
                                prefer = "resolution=merge-duplicates,return=representation",
                                onConflict = "id"
                            )
                        } catch (ex: Exception) {
                            Log.e("MailRepository", "Failed to sync password to public user table", ex)
                        }

                        return@withContext Result.success(userWithCorrectPassword)
                    }
                } else {
                    val errorBody = authResponse.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Supabase Auth password login failed: ${authResponse.code()} $errorBody")

                    // If Supabase specifically rejected credentials, return failure immediately.
                    if (authResponse.code() == 400 || errorBody.contains("invalid_credentials") || errorBody.contains("invalid_grant")) {
                        if (matchedUser == null) {
                            return@withContext Result.failure(Exception("Account not found. Please register a new account first!"))
                        } else {
                            return@withContext Result.failure(Exception("Incorrect password. Please try again."))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during Supabase Auth password login, falling back to local...", e)
            }
        }

        // 2. Fallback to Local Auth (offline or when Supabase is disabled)
        val localUser = userDao.getUserByIdentifier(cleanIdentifier)
        if (localUser != null) {
            if (localUser.password == password) {
                userDao.replaceActiveUser(localUser)
                return@withContext Result.success(localUser)
            } else {
                return@withContext Result.failure(Exception("Incorrect password. Please try again."))
            }
        }

        return@withContext Result.failure(Exception("Account not found. Please register a new account first!"))
    }

    suspend fun loginWithClerk(
        clerkUser: com.clerk.user.User
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        
        val emailAddress = clerkUser.emailAddresses.firstOrNull()?.emailAddress ?: ""
        val username = clerkUser.username ?: emailAddress.substringBefore("@")
        
        // Generate a standard timestamp
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val timestamp = sdf.format(Date())
        
        // Construct UserEntity. We map Clerk's user ID to UserEntity's ID.
        // We store their email in the deviceToken field as used throughout this application.
        val finalUser = UserEntity(
            id = clerkUser.id,
            deviceToken = emailAddress,
            username = username,
            password = "ClerkUserPass123!", // Dummy password for Local Auth fallback if offline
            isAdmin = false,
            createdAt = timestamp
        )

        // Save Clerk authenticated user locally
        userDao.replaceActiveUser(finalUser)

        // Save/Sync Clerk user to Supabase public users table if Supabase is enabled
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = com.example.core.network.SupabaseApi.createService(config.url)
                val response = api.createUser(
                    user = SupabaseUser.fromEntity(finalUser),
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}",
                    prefer = "resolution=merge-duplicates,return=representation",
                    onConflict = "id"
                )
                if (response.isSuccessful) {
                    Log.i("MailRepository", "Successfully synchronized Clerk user to Supabase database public table")
                } else {
                    val errorBody = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Failed to sync Clerk user to Supabase table: ${response.code()} $errorBody")
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during Clerk user sync to Supabase table", e)
            }
        }

        return@withContext Result.success(finalUser)
    }

    suspend fun loginWithGoogleIdToken(
        idToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!config.isSupabaseEnabled || config.url.isBlank() || config.anonKey.isBlank()) {
            return@withContext Result.failure(Exception("Supabase integration is not enabled. Please enable it in Settings first!"))
        }

        try {
            val api = com.example.core.network.SupabaseApi.createService(config.url)
            
            val req = com.example.core.network.SupabaseIdTokenRequest(
                provider = "google",
                idToken = idToken
            )
            val authResponse = api.loginWithIdToken(
                request = req,
                apiKey = config.anonKey
            )

            if (authResponse.isSuccessful) {
                val authBody = authResponse.body()
                val authUser = authBody?.user
                val accessToken = authBody?.accessToken
                if (authUser != null) {
                    val resolvedEmail = authUser.email ?: ""
                    
                    // Use the user's own Access Token for Bearer Authorization when interacting with Supabase functions and tables.
                    // This ensures full compliance with Supabase Row Level Security (RLS) rules.
                    val bearerToken = if (!accessToken.isNullOrBlank()) "Bearer $accessToken" else "Bearer ${config.anonKey}"
                    
                    var matchedUser: UserEntity? = null
                    
                    // 1. Try to find the user by their exact Supabase Auth UUID (most robust)
                    try {
                        val remoteUsersById = api.getUserById(
                            idFilter = "eq.${authUser.id}",
                            apiKey = config.anonKey,
                            authHeader = bearerToken
                        )
                        if (remoteUsersById.isNotEmpty()) {
                            matchedUser = remoteUsersById.first()
                        }
                    } catch (e: Exception) {
                        Log.w("MailRepository", "Lookup profile by ID during Google auth failed", e)
                    }

                    // 2. If not found by ID, fallback to searching by Email
                    if (matchedUser == null && resolvedEmail.isNotBlank()) {
                        try {
                            val remoteUsersByEmail = api.getUser(
                                deviceToken = "eq.$resolvedEmail",
                                apiKey = config.anonKey,
                                authHeader = bearerToken
                            )
                            if (remoteUsersByEmail.isNotEmpty()) {
                                matchedUser = remoteUsersByEmail.first()
                            }
                        } catch (e: Exception) {
                            Log.w("MailRepository", "Lookup profile by email during Google auth failed", e)
                        }
                    }

                    if (isRegisterOnly && matchedUser != null) {
                        return@withContext Result.failure(Exception("This Google account is already registered! Please use the Login screen to log in."))
                    }

                    if (isLoginOnly && matchedUser == null) {
                        return@withContext Result.failure(Exception("This Google account is not registered yet! Please use the Registration screen to sign up."))
                    }

                    val finalUser = matchedUser ?: UserEntity(
                        id = authUser.id,
                        deviceToken = resolvedEmail,
                        username = resolvedEmail.substringBefore("@"),
                        password = "OAuthUserPass123!",
                        isAdmin = false,
                        createdAt = null
                    )

                    userDao.replaceActiveUser(finalUser)

                    // 3. Sync or insert the Google authenticated user into Supabase's public users table
                    try {
                        val createResponse = api.createUser(
                            user = SupabaseUser.fromEntity(finalUser),
                            apiKey = config.anonKey,
                            authHeader = bearerToken,
                            prefer = "resolution=merge-duplicates,return=representation",
                            onConflict = "id"
                        )
                        if (createResponse.isSuccessful) {
                            Log.i("MailRepository", "Google user profile successfully synchronized in Supabase database")
                        } else {
                            val errorBody = createResponse.errorBody()?.string() ?: ""
                            Log.e("MailRepository", "Supabase DB sync failed: ${createResponse.code()} $errorBody")
                        }
                    } catch (ex: Exception) {
                        Log.e("MailRepository", "Failed to sync Google user to public table", ex)
                    }

                    return@withContext Result.success(finalUser)
                }
            }
            
            val errorBody = authResponse.errorBody()?.string() ?: "Google authentication failed"
            return@withContext Result.failure(Exception("Google Sign-In Failed: $errorBody"))
        } catch (e: Exception) {
            Log.e("MailRepository", "Error during Google ID Token login", e)
            return@withContext Result.failure(Exception("Google Auth failed: ${e.localizedMessage}"))
        }
    }

    suspend fun loginWithSupabaseAccessToken(
        accessToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!config.isSupabaseEnabled || config.url.isBlank() || config.anonKey.isBlank()) {
            return@withContext Result.failure(Exception("Supabase integration is not enabled. Please enable it in Settings first!"))
        }

        try {
            val api = com.example.core.network.SupabaseApi.createService(config.url)
            
            val userResponse = api.getCurrentUser(
                apiKey = config.anonKey,
                authHeader = "Bearer $accessToken"
            )

            if (userResponse.isSuccessful) {
                val authUser = userResponse.body()
                if (authUser != null) {
                    val resolvedEmail = authUser.email ?: ""
                    val bearerToken = "Bearer $accessToken"
                    
                    var matchedUser: UserEntity? = null
                    
                    // 1. Try to find the user by their exact Supabase Auth UUID
                    try {
                        val remoteUsersById = api.getUserById(
                            idFilter = "eq.${authUser.id}",
                            apiKey = config.anonKey,
                            authHeader = bearerToken
                        )
                        if (remoteUsersById.isNotEmpty()) {
                            matchedUser = remoteUsersById.first()
                        }
                    } catch (e: Exception) {
                        Log.w("MailRepository", "Lookup profile by ID during Google auth failed", e)
                    }

                    // 2. If not found by ID, fallback to searching by Email
                    if (matchedUser == null && resolvedEmail.isNotBlank()) {
                        try {
                            val remoteUsersByEmail = api.getUser(
                                deviceToken = "eq.$resolvedEmail",
                                apiKey = config.anonKey,
                                authHeader = bearerToken
                            )
                            if (remoteUsersByEmail.isNotEmpty()) {
                                matchedUser = remoteUsersByEmail.first()
                            }
                        } catch (e: Exception) {
                            Log.w("MailRepository", "Lookup profile by email during Google auth failed", e)
                        }
                    }

                    if (isRegisterOnly && matchedUser != null) {
                        return@withContext Result.failure(Exception("This Google account is already registered! Please use the Login screen to log in."))
                    }

                    if (isLoginOnly && matchedUser == null) {
                        return@withContext Result.failure(Exception("This Google account is not registered yet! Please use the Registration screen to sign up."))
                    }

                    val finalUser = matchedUser ?: UserEntity(
                        id = authUser.id,
                        deviceToken = resolvedEmail,
                        username = if (resolvedEmail.contains("@")) resolvedEmail.substringBefore("@") else "User",
                        password = "OAuthUserPass123!",
                        isAdmin = false,
                        createdAt = null
                    )

                    userDao.replaceActiveUser(finalUser)

                    // 3. Sync or insert the Google authenticated user into Supabase's public users table
                    try {
                        val createResponse = api.createUser(
                            user = SupabaseUser.fromEntity(finalUser),
                            apiKey = config.anonKey,
                            authHeader = bearerToken,
                            prefer = "resolution=merge-duplicates,return=representation",
                            onConflict = "id"
                        )
                        if (createResponse.isSuccessful) {
                            Log.i("MailRepository", "Google user profile successfully synchronized in Supabase database")
                        } else {
                            val errorBody = createResponse.errorBody()?.string() ?: ""
                            Log.e("MailRepository", "Supabase DB sync failed: ${createResponse.code()} $errorBody")
                        }
                    } catch (ex: Exception) {
                        Log.e("MailRepository", "Failed to sync Google user to public table", ex)
                    }

                    return@withContext Result.success(finalUser)
                }
            }
            
            val errorMsg = userResponse.errorBody()?.string() ?: "Failed to validate Supabase session"
            return@withContext Result.failure(Exception("Supabase token validation failed: $errorMsg"))
        } catch (e: Exception) {
            Log.e("MailRepository", "Error during loginWithSupabaseAccessToken", e)
            return@withContext Result.failure(Exception("Google web authentication failed: ${e.localizedMessage}"))
        }
    }

    suspend fun resetPassword(
        email: String,
        otpCode: String,
        newPassword: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        
        var remoteUserId = UUID.randomUUID().toString()
        var tokenToUse: String? = null
        
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                
                // 1. Verify the recovery OTP first to get the active session token and user ID
                val verifyReq = com.example.core.network.SupabaseVerifyRequest(
                    email = cleanEmail,
                    token = otpCode,
                    type = "recovery"
                )
                var verifyRes = api.verifyOtp(verifyReq, config.anonKey)
                if (!verifyRes.isSuccessful) {
                    Log.w("MailRepository", "verifyOtp with recovery failed, trying email type")
                    verifyRes = api.verifyOtp(verifyReq.copy(type = "email"), config.anonKey)
                }
                
                if (verifyRes.isSuccessful) {
                    val authBody = verifyRes.body()
                    tokenToUse = authBody?.accessToken
                    remoteUserId = authBody?.user?.id ?: remoteUserId
                    Log.i("MailRepository", "Recovery OTP verified successfully! User ID: $remoteUserId")
                } else {
                    val errorMsg = verifyRes.errorBody()?.string() ?: "Invalid OTP Code"
                    Log.e("MailRepository", "Failed to verify recovery OTP: $errorMsg")
                    return@withContext Result.failure(Exception("OTP Verification Failed: $errorMsg"))
                }
                
                // 2. Use the verified session token to update the user's password directly in Supabase Auth
                if (!tokenToUse.isNullOrBlank()) {
                    val updateRequest = com.example.core.network.SupabaseUpdateUserPasswordRequest(password = newPassword)
                    val updateResponse = api.updateUserPassword(
                        request = updateRequest,
                        apiKey = config.anonKey,
                        authHeader = "Bearer $tokenToUse"
                    )
                    if (updateResponse.isSuccessful) {
                        Log.i("MailRepository", "Successfully updated user password via verified recovery session!")
                    } else {
                        val errorMsg = updateResponse.errorBody()?.string() ?: "Failed to update password"
                        Log.e("MailRepository", "Failed to update user password: $errorMsg")
                        return@withContext Result.failure(Exception("Password Update Failed: $errorMsg"))
                    }
                } else {
                    return@withContext Result.failure(Exception("Failed to establish password reset session. Please request a new OTP."))
                }
                
                // 3. Query existing profile from public table to preserve their username or details
                var matchedUser: UserEntity? = null
                try {
                    val remoteUsers = api.getUser(
                        deviceToken = "eq.$cleanEmail",
                        apiKey = config.anonKey,
                        authHeader = "Bearer ${config.anonKey}"
                    )
                    matchedUser = remoteUsers.firstOrNull()
                } catch (e: Exception) {
                    Log.w("MailRepository", "Failed to fetch profile during reset", e)
                }
                
                val updatedUser = UserEntity(
                    id = remoteUserId,
                    deviceToken = cleanEmail,
                    username = matchedUser?.username ?: cleanEmail.substringBefore("@"),
                    password = newPassword,
                    isAdmin = matchedUser?.isAdmin ?: false,
                    createdAt = matchedUser?.createdAt
                )
                
                // 4. Save locally and sync/merge to Supabase public users table
                userDao.replaceActiveUser(updatedUser)
                
                api.createUser(
                    user = SupabaseUser.fromEntity(updatedUser),
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}",
                    prefer = "resolution=merge-duplicates,return=representation",
                    onConflict = "id"
                )
                
                return@withContext Result.success(true)
                
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during Supabase password reset", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Password reset requires a secure, live Supabase backend connection. Offline/demo OTP mode is disabled for security reasons."))
        }
    }

    suspend fun verifyOtpForReset(email: String, code: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val request = com.example.core.network.SupabaseVerifyRequest(
                    email = cleanEmail,
                    token = code,
                    type = "recovery"
                )
                val response = api.verifyOtp(request, config.anonKey)
                
                if (response.isSuccessful) {
                    return@withContext Result.success(true)
                } else {
                    val fallbackRequest = request.copy(type = "email")
                    val fallbackResponse = api.verifyOtp(fallbackRequest, config.anonKey)
                    if (fallbackResponse.isSuccessful) {
                        return@withContext Result.success(true)
                    }
                    val errorBody = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Supabase verifyOtp recovery failed: ${response.code()} $errorBody")
                    return@withContext Result.failure(Exception("Invalid verification code. Please check the code and try again."))
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Exception during verifyOtp recovery", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Password reset verification requires a secure, live Supabase backend connection. Offline/demo OTP mode is disabled for security reasons."))
        }
    }

    private suspend fun getOrCreateUserForEmail(email: String, presetUserId: String? = null): UserEntity {
        val config = getSupabaseConfig()
        val id = presetUserId ?: UUID.randomUUID().toString()
        
        // Let's see if we have a user with this email locally
        val activeUser = userDao.getActiveUser()
        if (activeUser != null && activeUser.deviceToken == email) {
            return activeUser
        }
        
        // Query Supabase rest table to see if user already exists
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteUsers = api.getUser(
                    deviceToken = "eq.$email",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteUsers.isNotEmpty()) {
                    val user = remoteUsers.first()
                    userDao.replaceActiveUser(user)
                    return user
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to query user in getOrCreateUserForEmail", e)
            }
        }
        
        // Create new user entity
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val timestamp = sdf.format(Date())
        val username = email.substringBefore("@")
        val newUser = UserEntity(
            id = id,
            deviceToken = email, // We store the email in deviceToken so it acts as email identifier!
            username = username,
            isAdmin = false,
            createdAt = timestamp
        )
        
        // Save locally
        userDao.replaceActiveUser(newUser)
        
        // Save to Supabase
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                api.createUser(
                    user = SupabaseUser.fromEntity(newUser),
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}",
                    prefer = "resolution=merge-duplicates,return=representation",
                    onConflict = "id"
                )
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to insert user on Supabase", e)
            }
        }
        
        return newUser
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        userDao.clearAllUsers()
        inboxDao.clearAllInboxes()
        messageDao.clearAllMessages()
    }


    // --- Profile Management ---
    suspend fun updateUsername(userId: String, username: String) = withContext(Dispatchers.IO) {
        userDao.updateUsername(userId, username)
        
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val updates = mapOf("username" to username)
                api.updateUsername(
                    idFilter = "eq.$userId",
                    updates = updates,
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to update username on Supabase", e)
            }
        }
    }

    suspend fun updateAdminPrivilege(userId: String, isAdmin: Boolean) = withContext(Dispatchers.IO) {
        val activeUser = userDao.getActiveUser()
        if (activeUser != null && activeUser.id == userId) {
            userDao.updateAdminPrivilege(userId, isAdmin)
        }
        
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val updates = mapOf("is_admin" to isAdmin)
                api.updateUserAdmin(
                    idFilter = "eq.$userId",
                    updates = updates,
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                Log.i("MailRepository", "Successfully synchronized admin status to Supabase")
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync admin privilege to Supabase", e)
            }
        }
    }

    // --- Inbox Operations ---
    suspend fun generateNewInbox(userId: String, requestedAddress: String? = null): InboxEntity = withContext(Dispatchers.IO) {
        val domain = "hx.favglobal.in"
        val cleanEmail = (requestedAddress?.trim() ?: run {
            val length = (7..8).random()
            val allowedChars = ('a'..'z')
            val randomString = (1..length).map { allowedChars.random() }.joinToString("")
            "$randomString@$domain"
        }).lowercase()

        val inboxId = UUID.randomUUID().toString()
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val timestamp = sdf.format(Date())

        var finalUserId = userId
        val activeUser = userDao.getActiveUser()
        var updatedInbox = InboxEntity(
            id = inboxId,
            userId = finalUserId,
            emailAddress = cleanEmail,
            createdAt = timestamp
        )

        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                
                // 1. Ensure user exists on Supabase to prevent foreign key violation on user_id
                if (activeUser != null) {
                    var remoteUsers = emptyList<UserEntity>()
                    try {
                        remoteUsers = api.getUserById(
                            idFilter = "eq.${activeUser.id}",
                            apiKey = config.anonKey,
                            authHeader = "Bearer ${config.anonKey}"
                        )
                    } catch (e: Exception) {
                        Log.w("MailRepository", "Failed to query user by ID, trying deviceToken", e)
                    }
                    if (remoteUsers.isEmpty()) {
                        try {
                            remoteUsers = api.getUser(
                                deviceToken = "eq.${activeUser.deviceToken}",
                                apiKey = config.anonKey,
                                authHeader = "Bearer ${config.anonKey}"
                            )
                        } catch (e: Exception) {
                            Log.w("MailRepository", "Failed to query user by deviceToken", e)
                        }
                    }
                    if (remoteUsers.isNotEmpty()) {
                        val remoteUser = remoteUsers.first()
                        finalUserId = remoteUser.id
                        updatedInbox = updatedInbox.copy(userId = finalUserId)
                    } else {
                        Log.i("MailRepository", "User not found on Supabase during inbox creation. Provisioning user first...")
                        val userResponse = api.createUser(
                            user = SupabaseUser.fromEntity(activeUser),
                            apiKey = config.anonKey,
                            authHeader = "Bearer ${config.anonKey}",
                            prefer = "resolution=merge-duplicates,return=representation",
                            onConflict = "id"
                        )
                        if (!userResponse.isSuccessful) {
                            val errorMsg = userResponse.errorBody()?.string() ?: ""
                            Log.e("MailRepository", "Failed to provision user during inbox generation: ${userResponse.code()} $errorMsg")
                            handleSupabaseError(userResponse.code(), errorMsg)
                        }
                    }
                }

                // 2. Insert the inbox
                val response = api.createInbox(
                    inbox = updatedInbox,
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}",
                    prefer = "resolution=merge-duplicates,return=representation",
                    onConflict = "email_address"
                )
                if (response.isSuccessful) {
                    val savedInbox = response.body()?.firstOrNull() ?: updatedInbox
                    inboxDao.insertInbox(savedInbox)
                    return@withContext savedInbox
                } else {
                    val errorMsg = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Failed to register inbox on Supabase: ${response.code()} $errorMsg")
                    handleSupabaseError(response.code(), errorMsg)
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to register inbox on Supabase", e)
                handleSupabaseException(e)
            }
        }

        // Save locally
        inboxDao.insertInbox(updatedInbox)
        return@withContext updatedInbox
    }

    suspend fun fetchInboxes(userId: String) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteInboxes = api.getInboxes(
                    userIdFilter = "eq.$userId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteInboxes.isNotEmpty()) {
                    inboxDao.insertInboxes(remoteInboxes)
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync inboxes with Supabase", e)
            }
        }
    }

    suspend fun deleteInbox(inboxId: String) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                
                // First delete all messages belonging to this inbox remotely on Supabase
                api.deleteMessagesForInboxRemote(
                    inboxIdFilter = "eq.$inboxId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                
                // Then delete the inbox itself remotely on Supabase
                api.deleteInboxRemote(
                    idFilter = "eq.$inboxId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                Log.i("MailRepository", "Successfully deleted inbox $inboxId and its messages from Supabase.")
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to delete inbox/messages from Supabase: ${e.localizedMessage}")
            }
        }
        inboxDao.deleteInbox(inboxId)
        messageDao.deleteMessagesForInbox(inboxId)
    }

    // --- Message Operations ---
    suspend fun fetchMessagesForInbox(inboxId: String) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteMessages = api.getMessages(
                    inboxIdFilter = "eq.$inboxId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteMessages.isNotEmpty()) {
                    messageDao.insertMessages(remoteMessages)
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync messages with Supabase", e)
            }
        }
    }

    // --- System Reset (for test/admin) ---
    suspend fun clearLocalCache() = withContext(Dispatchers.IO) {
        userDao.clearAllUsers()
        inboxDao.clearAllInboxes()
        messageDao.clearAllMessages()
    }

    // --- Search Users (for Admin) ---
    suspend fun searchUsers(query: String): List<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val allUsersList = mutableListOf<UserEntity>()
                var offset = 0
                val pageSize = 1000
                var hasMore = true

                while (hasMore) {
                    val range = "$offset-${offset + pageSize - 1}"
                    val page = if (query.isBlank()) {
                        api.getAllUsers(config.anonKey, "Bearer ${config.anonKey}", range)
                    } else {
                        api.searchUsers("ilike.%$query%", config.anonKey, "Bearer ${config.anonKey}", range)
                    }
                    if (page.isEmpty()) {
                        hasMore = false
                    } else {
                        allUsersList.addAll(page)
                        offset += page.size
                        if (page.size < pageSize) {
                            hasMore = false
                        }
                    }
                }

                // Do NOT insert global users into userDao since it will corrupt the single active user session.
                return@withContext allUsersList
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to search users on Supabase, falling back to local DB", e)
            }
        }
        
        return@withContext if (query.isBlank()) {
            userDao.getAllUsersLocal()
        } else {
            userDao.searchUsersLocal("%$query%")
        }
    }

    // --- Transfer Mailbox Ownership ---
    suspend fun transferInbox(inboxId: String, targetUsername: String): Boolean = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        var targetUser: UserEntity? = null
        val cleanIdentifier = targetUsername.trim()
        val isEmail = cleanIdentifier.contains("@")

        // 1. Find user by exact username or email
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val matchedUsers = if (isEmail) {
                    api.getUser("eq.$cleanIdentifier", config.anonKey, "Bearer ${config.anonKey}")
                } else {
                    api.searchUsers("eq.$cleanIdentifier", config.anonKey, "Bearer ${config.anonKey}")
                }
                if (matchedUsers.isNotEmpty()) {
                    targetUser = matchedUsers.first()
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to find target user on Supabase", e)
            }
        }

        if (targetUser == null) {
            targetUser = userDao.getUserByIdentifier(cleanIdentifier)
        }

        if (targetUser == null) {
            return@withContext false
        }

        // 2. Perform the update
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                
                // Try calling the transaction RPC first for ACID integrity & safety
                val inboxEntity = inboxDao.getInboxById(inboxId)
                val emailAddress = inboxEntity?.emailAddress ?: ""
                val activeUserId = userDao.getActiveUser()?.id ?: ""
                
                var rpcSuccess = false
                if (emailAddress.isNotEmpty()) {
                    try {
                        val rpcResponse = api.transferMailboxOwnershipRpc(
                            payload = mapOf(
                                "p_email_address" to emailAddress,
                                "p_target_username" to targetUser.username,
                                "p_sender_id" to activeUserId
                            ),
                            apiKey = config.anonKey,
                            authHeader = "Bearer ${config.anonKey}"
                        )
                        rpcSuccess = rpcResponse.isSuccessful
                    } catch (rpcEx: Exception) {
                        Log.w("MailRepository", "RPC transaction failed or not found, falling back to direct table update", rpcEx)
                    }
                }

                if (!rpcSuccess) {
                    // Fallback: direct table update
                    api.updateInboxOwner(
                        inboxIdFilter = "eq.$inboxId",
                        updates = mapOf("user_id" to targetUser.id),
                        apiKey = config.anonKey,
                        authHeader = "Bearer ${config.anonKey}"
                    )
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to transfer inbox on Supabase", e)
                return@withContext false
            }
        }

        // Locally, delete the inbox and its messages for the sender to revoke access
        inboxDao.deleteInbox(inboxId)
        messageDao.deleteMessagesForInbox(inboxId)

        return@withContext true
    }

    // --- Transfer Mailbox by Email Address ---
    suspend fun transferInboxByAddress(emailAddress: String, targetUsername: String): Boolean = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        var inboxToTransfer: InboxEntity? = null

        // 1. Find inbox by email address
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val inboxes = api.getInboxesByAddress("eq.$emailAddress", config.anonKey, "Bearer ${config.anonKey}")
                if (inboxes.isNotEmpty()) {
                    inboxToTransfer = inboxes.first()
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to find inbox by address on Supabase", e)
            }
        }

        if (inboxToTransfer == null) {
            inboxToTransfer = inboxDao.getInboxByAddress(emailAddress)
        }

        if (inboxToTransfer == null) {
            return@withContext false
        }

        // 2. Transfer using found ID
        return@withContext transferInbox(inboxToTransfer.id, targetUsername)
    }

    // --- Global Operations for Admin ---
    suspend fun getAllInboxesGlobal(): List<InboxEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val allInboxes = mutableListOf<InboxEntity>()
                var offset = 0
                val pageSize = 1000
                var hasMore = true

                while (hasMore) {
                    val range = "$offset-${offset + pageSize - 1}"
                    val page = api.getAllInboxes(config.anonKey, "Bearer ${config.anonKey}", range)
                    if (page.isEmpty()) {
                        hasMore = false
                    } else {
                        allInboxes.addAll(page)
                        offset += page.size
                        if (page.size < pageSize) {
                            hasMore = false
                        }
                    }
                }

                inboxDao.insertInboxes(allInboxes)
                return@withContext allInboxes
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to fetch all global inboxes from Supabase", e)
            }
        }
        return@withContext inboxDao.getAllInboxesLocal()
    }

    suspend fun getAllMessagesGlobal(): List<MessageEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val allMessages = mutableListOf<MessageEntity>()
                var offset = 0
                val pageSize = 1000
                var hasMore = true

                while (hasMore) {
                    val range = "$offset-${offset + pageSize - 1}"
                    val page = api.getAllMessages(config.anonKey, "Bearer ${config.anonKey}", range)
                    if (page.isEmpty()) {
                        hasMore = false
                    } else {
                        allMessages.addAll(page)
                        offset += page.size
                        if (page.size < pageSize) {
                            hasMore = false
                        }
                    }
                }

                messageDao.insertMessages(allMessages)
                return@withContext allMessages
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to fetch all global messages from Supabase", e)
            }
        }
        return@withContext messageDao.getAllMessagesLocal()
    }

    suspend fun deleteInboxGlobal(inboxId: String): Boolean = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        var success = true
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val response = api.deleteInboxRemote(
                    idFilter = "eq.$inboxId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to delete inbox remotely on Supabase", e)
                success = false
            }
        }
        inboxDao.deleteInbox(inboxId)
        messageDao.deleteMessagesForInbox(inboxId)
        return@withContext success
    }

    suspend fun deleteMessageGlobal(messageId: String): Boolean = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        var success = true
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val response = api.deleteMessageRemote(
                    idFilter = "eq.$messageId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to delete message remotely on Supabase", e)
                success = false
            }
        }
        messageDao.deleteMessage(messageId)
        return@withContext success
    }

    // --- Support Messages logic ---

    fun getSupportMessagesForUser(userId: String): Flow<List<SupportMessageEntity>> =
        supportMessageDao.getSupportMessagesForUserFlow(userId)

    fun getAllSupportMessages(): Flow<List<SupportMessageEntity>> =
        supportMessageDao.getAllSupportMessagesFlow()

    suspend fun fetchSupportMessages(userId: String) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteMessages = api.getSupportMessages(
                    userIdFilter = "eq.$userId",
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteMessages.isNotEmpty()) {
                    supportMessageDao.insertSupportMessages(remoteMessages)
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync support messages with Supabase", e)
            }
        }
    }

    suspend fun fetchAllSupportMessages() = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val remoteMessages = api.getAllSupportMessages(
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (remoteMessages.isNotEmpty()) {
                    supportMessageDao.insertSupportMessages(remoteMessages)
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to sync all support messages with Supabase", e)
            }
        }
    }

    suspend fun sendSupportMessage(userId: String, senderUsername: String, messageText: String): Boolean = withContext(Dispatchers.IO) {
        val messageId = UUID.randomUUID().toString()
        val simpleDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val isoTimestamp = simpleDateFormat.format(Date())
        val newMessage = SupportMessageEntity(
            id = messageId,
            userId = userId,
            senderUsername = senderUsername,
            messageText = messageText,
            replyText = null,
            createdAt = isoTimestamp,
            repliedAt = null,
            isReplied = false
        )

        val config = getSupabaseConfig()
        var success = true
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val response = api.createSupportMessage(
                    message = newMessage,
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                if (response.isSuccessful) {
                    val savedMessage = response.body()?.firstOrNull() ?: newMessage
                    supportMessageDao.insertSupportMessage(savedMessage)
                } else {
                    val errorMsg = response.errorBody()?.string() ?: ""
                    Log.e("MailRepository", "Failed to send support message to Supabase: ${response.code()} $errorMsg")
                    success = false
                }
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to send support message to Supabase", e)
                success = false
            }
        }

        if (!success) {
            // Local fallback
            supportMessageDao.insertSupportMessage(newMessage)
        }
        return@withContext success
    }

    suspend fun replySupportMessage(messageId: String, replyText: String): Boolean = withContext(Dispatchers.IO) {
        val simpleDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val isoTimestamp = simpleDateFormat.format(Date())
        val updates = SupportReplyRequest(
            replyText = replyText,
            repliedAt = isoTimestamp,
            isReplied = true
        )

        val config = getSupabaseConfig()
        var success = true
        if (config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()) {
            try {
                val api = SupabaseApi.createService(config.url)
                val response = api.replyToSupportMessage(
                    idFilter = "eq.$messageId",
                    updates = updates,
                    apiKey = config.anonKey,
                    authHeader = "Bearer ${config.anonKey}"
                )
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e("MailRepository", "Failed to reply support message on Supabase", e)
                success = false
            }
        }

        // Fetch support messages to refresh local DB or update locally if successful
        if (success) {
            fetchAllSupportMessages()
        }
        return@withContext success
    }
}
