package com.example.core.data

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.example.BuildConfig
import com.example.core.network.CircuitOpenException
import com.example.core.network.EgressMonitor
import com.example.core.network.SupabaseApi
import com.example.core.network.SupabaseAuthResponse
import com.example.core.network.SupabaseIdTokenRequest
import com.example.core.network.SupabaseOtpRequest
import com.example.core.network.SupabasePasswordAuthRequest
import com.example.core.network.SupabaseRefreshTokenRequest
import com.example.core.network.SupabaseUpdateUserPasswordRequest
import com.example.core.network.SupabaseVerifyRequest
import com.example.core.security.SecurePrefsHelper
import com.example.core.utils.HtmlUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class MailRepository(
    private val context: Context,
    private val database: AppDatabase
) {
    private val sharedPrefs = context.getSharedPreferences("temp_mail_prefs", Context.MODE_PRIVATE)
    private val userDao = database.userDao()
    private val inboxDao = database.inboxDao()
    private val messageDao = database.messageDao()
    private val supportMessageDao = database.supportMessageDao()
    private val secureRandom = SecureRandom()

    @Volatile
    private var inMemoryAccessToken: String? = null

    @Volatile
    private var inMemoryRefreshToken: String? = null

    companion object {
        private const val TAG = "MailRepository"
        private const val PAGE_SIZE = 25
        private const val MAX_INBOXES_PER_USER = 25

        // Minimum cooldown windows to prevent duplicate/burst egress
        private const val PROFILE_SYNC_COOLDOWN_MS = 10 * 60 * 1000L // 10 minutes
        private const val INBOX_SYNC_COOLDOWN_MS = 30 * 1000L        // 30 seconds
        private const val MESSAGE_SYNC_COOLDOWN_MS = 10 * 1000L      // 10 seconds
        private const val SUPPORT_SYNC_COOLDOWN_MS = 30 * 1000L      // 30 seconds
        private const val GENERATE_INBOX_COOLDOWN_MS = 5 * 1000L     // 5 seconds
        private const val OTP_SEND_COOLDOWN_MS = 60 * 1000L          // 60 seconds

        // Process-wide in-flight deduplication & cooldown trackers
        private val inFlightRequests = ConcurrentHashMap.newKeySet<String>()
        private val lastSyncTimestamps = ConcurrentHashMap<String, Long>()
        private val lastOtpTimestamps = ConcurrentHashMap<String, Long>()

        @Volatile
        private var lastInboxGenerationMs: Long = 0L

        @Volatile
        private var lastErrorToastMs: Long = 0L
    }

    // --- Helper functions for throttled error reporting ---
    private suspend fun handleSupabaseError(code: Int, rawError: String) {
        val now = System.currentTimeMillis()
        if (now - lastErrorToastMs < 10_000L) return
        lastErrorToastMs = now

        val userFriendlyMessage = when (code) {
            402, 429 -> "Supabase quota or rate limit reached. Auto-sync paused to save egress."
            503, 504, 540 -> "Supabase project is paused or temporarily unavailable. Showing cached data."
            404 -> "Supabase Sync Failed (404): Table or schema not found."
            401, 403 -> "Supabase Sync Failed ($code): Unauthorized. Please sign in again or check RLS policies."
            409 -> "Resource already exists on the database."
            else -> "Supabase Sync Failed ($code)"
        }
        if (BuildConfig.DEBUG) {
            Log.e(TAG, "Supabase HTTP $code: ${rawError.take(200)}")
        } else {
            Log.w(TAG, "Supabase HTTP $code")
        }
        withContext(Dispatchers.Main) {
            Toast.makeText(context, userFriendlyMessage, Toast.LENGTH_SHORT).show()
        }
    }

    private suspend fun handleSupabaseException(e: Exception) {
        if (e is CircuitOpenException) {
            Log.w(TAG, e.message ?: "Supabase paused by circuit breaker")
            return
        }
        Log.e(TAG, "Supabase Network Error: ${e.localizedMessage}")
        val now = System.currentTimeMillis()
        if (now - lastErrorToastMs < 15_000L) return
        lastErrorToastMs = now
        withContext(Dispatchers.Main) {
            Toast.makeText(context, "Unable to reach Supabase right now. Showing local cache.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isoNow(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date())
    }

    // --- Auto-Sync Pause Toggle ---
    fun isAutoSyncPaused(): Boolean = sharedPrefs.getBoolean("auto_sync_paused", false)

    fun setAutoSyncPaused(paused: Boolean) {
        sharedPrefs.edit().putBoolean("auto_sync_paused", paused).apply()
    }

    // --- Session JWT Management (In-Memory + Android Keystore fallback) ---
    private fun saveAuthSession(auth: SupabaseAuthResponse?) {
        val token = auth?.accessToken
        if (token.isNullOrBlank()) return
        inMemoryAccessToken = token
        inMemoryRefreshToken = auth.refreshToken ?: ""
        val expiresInSec = auth.expiresIn ?: 3600L
        val expiresAtMs = System.currentTimeMillis() + ((expiresInSec - 60L).coerceAtLeast(60L) * 1000L)
        sharedPrefs.edit()
            .putString("supabase_access_token", SecurePrefsHelper.encrypt(token))
            .putString("supabase_refresh_token", SecurePrefsHelper.encrypt(auth.refreshToken ?: ""))
            .putLong("supabase_token_expires_at", expiresAtMs)
            .apply()
    }

    private fun saveAccessTokenOnly(accessToken: String) {
        if (accessToken.isBlank()) return
        inMemoryAccessToken = accessToken
        val expiresAtMs = System.currentTimeMillis() + (55 * 60 * 1000L)
        sharedPrefs.edit()
            .putString("supabase_access_token", SecurePrefsHelper.encrypt(accessToken))
            .putLong("supabase_token_expires_at", expiresAtMs)
            .apply()
    }

    private fun clearAuthSession() {
        inMemoryAccessToken = null
        inMemoryRefreshToken = null
        sharedPrefs.edit()
            .remove("supabase_access_token")
            .remove("supabase_refresh_token")
            .remove("supabase_token_expires_at")
            .apply()
    }

    private suspend fun getAuthHeader(config: SupabaseConfig): String {
        val expiresAt = sharedPrefs.getLong("supabase_token_expires_at", 0L)
        val now = System.currentTimeMillis()
        val isNotExpired = expiresAt == 0L || now < expiresAt

        val memoryToken = inMemoryAccessToken
        if (!memoryToken.isNullOrBlank() && isNotExpired) {
            return "Bearer $memoryToken"
        }

        val storedToken = SecurePrefsHelper.getDecryptedString(sharedPrefs, "supabase_access_token")
            ?: sharedPrefs.getString("supabase_access_token", null)?.takeUnless { it.startsWith("enc_v1:") }

        if (!storedToken.isNullOrBlank() && isNotExpired) {
            inMemoryAccessToken = storedToken
            return "Bearer $storedToken"
        }

        val refreshToken = inMemoryRefreshToken
            ?: SecurePrefsHelper.getDecryptedString(sharedPrefs, "supabase_refresh_token")
            ?: sharedPrefs.getString("supabase_refresh_token", null)?.takeUnless { it.startsWith("enc_v1:") }

        if (!refreshToken.isNullOrBlank() && !EgressMonitor.isCircuitOpen()) {
            try {
                val api = SupabaseApi.createService(config.url, context)
                val refreshRes = api.refreshSession(
                    request = SupabaseRefreshTokenRequest(refreshToken = refreshToken),
                    apiKey = config.anonKey
                )
                if (refreshRes.isSuccessful) {
                    val body = refreshRes.body()
                    saveAuthSession(body)
                    if (!body?.accessToken.isNullOrBlank()) {
                        return "Bearer ${body!!.accessToken}"
                    }
                } else if (refreshRes.code() in listOf(400, 401, 403)) {
                    clearAuthSession()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Token refresh failed: ${e.localizedMessage}")
            }
        }

        // Never send an expired JWT to PostgREST; fall back cleanly to anonKey
        if (!isNotExpired) {
            inMemoryAccessToken = null
        }
        return if (!storedToken.isNullOrBlank() && isNotExpired) "Bearer $storedToken" else "Bearer ${config.anonKey}"
    }

    private fun createApi(config: SupabaseConfig): SupabaseApi =
        SupabaseApi.createService(config.url, context)

    private fun isSupabaseReady(config: SupabaseConfig): Boolean =
        config.isSupabaseEnabled && config.url.isNotBlank() && config.anonKey.isNotBlank()

    // --- Core Flows ---
    val activeUserFlow: Flow<UserEntity?> = userDao.getActiveUserFlow()

    fun getInboxesForUser(userId: String): Flow<List<InboxEntity>> = inboxDao.getInboxesForUser(userId)

    fun getMessagesForInbox(inboxId: String): Flow<List<MessageEntity>> = messageDao.getMessagesForInbox(inboxId)

    fun getAllMessagesFlow(): Flow<List<MessageEntity>> = messageDao.getAllMessagesLocalFlow()

    // --- Configuration Accessors (reads SharedPreferences or BuildConfig from .env/Secrets) ---
    fun getSupabaseConfig(): SupabaseConfig {
        fun cleanConfigValue(raw: String?, placeholder: String): String {
            val cleaned = raw?.trim()?.trim('"', '\'') ?: ""
            return if (cleaned.isBlank() || cleaned == placeholder) "" else cleaned
        }

        val savedUrl = cleanConfigValue(sharedPrefs.getString("supabase_url", null), "YOUR_SUPABASE_URL")
        val buildUrl = cleanConfigValue(BuildConfig.SUPABASE_URL, "YOUR_SUPABASE_URL")
        val url = savedUrl.ifBlank { buildUrl }

        val savedKey = cleanConfigValue(
            SecurePrefsHelper.getDecryptedString(sharedPrefs, "supabase_anon_key"),
            "YOUR_SUPABASE_ANON_KEY"
        )
        val buildKey = cleanConfigValue(BuildConfig.SUPABASE_ANON_KEY, "YOUR_SUPABASE_ANON_KEY")
        val key = savedKey.ifBlank { buildKey }

        val enabled = url.isNotBlank() && key.isNotBlank()
        val savedGoogleClientId = cleanConfigValue(sharedPrefs.getString("google_client_id", null), "")
        val buildGoogleClientId = cleanConfigValue(BuildConfig.GOOGLE_CLIENT_ID, "")
        val googleClientId = savedGoogleClientId.ifBlank { buildGoogleClientId }
        return SupabaseConfig(url, key, enabled, googleClientId)
    }

    suspend fun saveSupabaseConfig(url: String, key: String, enabled: Boolean, googleClientId: String = "") =
        withContext(Dispatchers.IO) {
            sharedPrefs.edit()
                .putString("supabase_url", url.trim())
                .putString("supabase_anon_key", SecurePrefsHelper.encrypt(key.trim()))
                .putBoolean("supabase_enabled", enabled)
                .putString("google_client_id", googleClientId.trim())
                .apply()

            handleAutoLogin()
        }

    // --- Auto Login Identity Resolution (with cooldown to avoid repeated profile reads) ---
    suspend fun handleAutoLogin(): UserEntity? = withContext(Dispatchers.IO) {
        val localUser = userDao.getActiveUser() ?: return@withContext null
        val config = getSupabaseConfig()
        if (isSupabaseReady(config) && !EgressMonitor.isCircuitOpen()) {
            val syncKey = "profile_${localUser.id}"
            val lastSync = lastSyncTimestamps[syncKey] ?: 0L
            if (System.currentTimeMillis() - lastSync >= PROFILE_SYNC_COOLDOWN_MS && inFlightRequests.add(syncKey)) {
                try {
                    val api = createApi(config)
                    val remoteUsers = api.getUserById(
                        idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(localUser.id)}",
                        apiKey = config.anonKey,
                        authHeader = getAuthHeader(config)
                    )
                    lastSyncTimestamps[syncKey] = System.currentTimeMillis()
                    if (remoteUsers.isNotEmpty()) {
                        val remoteUser = remoteUsers.first().copy(password = "")
                        userDao.insertUser(remoteUser)
                        return@withContext remoteUser
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Auto-login profile sync skipped: ${e.localizedMessage}")
                } finally {
                    inFlightRequests.remove(syncKey)
                }
            }
        }
        return@withContext localUser
    }

    // --- Profile Management Sync (throttled to max once every 10 minutes unless forced) ---
    suspend fun syncUserProfile(userId: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        val localUser = userDao.getUserById(userId) ?: return@withContext
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext

        val syncKey = "profile_$userId"
        val now = System.currentTimeMillis()
        val lastSync = lastSyncTimestamps[syncKey] ?: 0L
        if (!force && now - lastSync < PROFILE_SYNC_COOLDOWN_MS) return@withContext
        if (!inFlightRequests.add(syncKey)) return@withContext

        try {
            val api = createApi(config)
            val remoteUsers = api.getUserById(
                idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(localUser.id)}",
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config)
            )
            lastSyncTimestamps[syncKey] = System.currentTimeMillis()
            if (remoteUsers.isNotEmpty()) {
                val remoteUser = remoteUsers.first().copy(password = "")
                val activeUser = userDao.getActiveUser()
                if (activeUser != null && activeUser.id == remoteUser.id) {
                    userDao.replaceActiveUser(remoteUser)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to sync user profile: ${e.localizedMessage}")
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    // --- Supabase Email OTP Login Flows (rate-limited to 1 request/60s per email) ---
    suspend fun sendOtp(email: String): Result<String?> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val now = System.currentTimeMillis()
        val lastSent = lastOtpTimestamps[cleanEmail] ?: 0L
        if (now - lastSent < OTP_SEND_COOLDOWN_MS) {
            val waitSec = ((OTP_SEND_COOLDOWN_MS - (now - lastSent)) / 1000L).coerceAtLeast(1L)
            return@withContext Result.failure(Exception("Please wait ${waitSec}s before requesting another code."))
        }

        val config = getSupabaseConfig()
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val response = api.sendOtp(SupabaseOtpRequest(email = cleanEmail), config.anonKey)
                if (response.isSuccessful) {
                    lastOtpTimestamps[cleanEmail] = now
                    return@withContext Result.success(null)
                } else {
                    if (BuildConfig.DEBUG) {
                        val errorBody = response.errorBody()?.string() ?: ""
                        Log.e(TAG, "Supabase sendOtp failed: ${response.code()} $errorBody")
                    } else {
                        Log.w(TAG, "Supabase sendOtp failed: ${response.code()}")
                    }
                    return@withContext Result.failure(Exception("Failed to send verification code (${response.code()})."))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception during sendOtp", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Supabase backend is not configured. Set SUPABASE_URL and SUPABASE_ANON_KEY."))
        }
    }

    suspend fun verifyOtp(email: String, code: String): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val response = api.verifyOtp(
                    SupabaseVerifyRequest(email = cleanEmail, token = code.trim(), type = "email"),
                    config.anonKey
                )
                if (response.isSuccessful) {
                    val authBody = response.body()
                    saveAuthSession(authBody)
                    val userId = authBody?.user?.id ?: UUID.randomUUID().toString()
                    val user = getOrCreateUserForEmail(cleanEmail, userId)
                    return@withContext Result.success(user)
                } else {
                    return@withContext Result.failure(Exception("Verification failed. Please check the OTP code."))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Exception during verifyOtp", e)
                return@withContext Result.failure(e)
            }
        } else {
            return@withContext Result.failure(Exception("Supabase backend is not configured."))
        }
    }

    suspend fun registerUser(
        email: String,
        username: String,
        password: String,
        otpCode: String
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val cleanUsername = HtmlUtils.sanitizePostgrestValue(username)
        val config = getSupabaseConfig()

        if (cleanUsername.isBlank()) {
            return@withContext Result.failure(Exception("Please enter a valid username."))
        }

        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase backend is not configured."))
        }

        val api = createApi(config)
        try {
            val usersByUsername = api.searchUsers(
                usernameQuery = "eq.$cleanUsername",
                apiKey = config.anonKey,
                authHeader = "Bearer ${config.anonKey}",
                limit = 1
            )
            if (usersByUsername.any { it.deviceToken != cleanEmail }) {
                return@withContext Result.failure(Exception("Username already taken. Please choose another username."))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Username uniqueness check skipped: ${e.localizedMessage}")
        }

        var remoteUserId = UUID.randomUUID().toString()
        var accessToken: String? = null

        try {
            val signUpReq = SupabasePasswordAuthRequest(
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
                saveAuthSession(authBody)
                remoteUserId = authBody?.user?.id ?: remoteUserId
                accessToken = authBody?.accessToken
            } else {
                val loginRes = api.loginWithPassword(
                    grantType = "password",
                    request = signUpReq,
                    apiKey = config.anonKey
                )
                if (loginRes.isSuccessful) {
                    val authBody = loginRes.body()
                    saveAuthSession(authBody)
                    remoteUserId = authBody?.user?.id ?: remoteUserId
                    accessToken = authBody?.accessToken
                }
            }

            if (otpCode.isNotBlank()) {
                val verifyReq = SupabaseVerifyRequest(email = cleanEmail, token = otpCode.trim(), type = "signup")
                var verifyRes = api.verifyOtp(verifyReq, config.anonKey)
                if (!verifyRes.isSuccessful) {
                    verifyRes = api.verifyOtp(verifyReq.copy(type = "email"), config.anonKey)
                }
                if (verifyRes.isSuccessful) {
                    val authBody = verifyRes.body()
                    saveAuthSession(authBody)
                    remoteUserId = authBody?.user?.id ?: remoteUserId
                    accessToken = authBody?.accessToken
                } else {
                    val errorBody = verifyRes.errorBody()?.string() ?: "Invalid OTP"
                    return@withContext Result.failure(Exception("Verification failed: $errorBody"))
                }
            }

            if (!accessToken.isNullOrBlank()) {
                api.updateUserPassword(
                    request = SupabaseUpdateUserPasswordRequest(password = password),
                    apiKey = config.anonKey,
                    authHeader = "Bearer $accessToken"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during registerUser", e)
            return@withContext Result.failure(e)
        }

        // Never store plaintext password locally in Room
        val newUser = UserEntity(
            id = remoteUserId,
            deviceToken = cleanEmail,
            username = cleanUsername,
            password = "",
            isAdmin = false,
            createdAt = isoNow()
        )
        userDao.replaceActiveUser(newUser)

        try {
            api.createUser(
                user = SupabaseUser.fromEntity(newUser),
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config),
                prefer = "resolution=merge-duplicates,return=minimal",
                onConflict = "id"
            )
            lastSyncTimestamps["profile_${newUser.id}"] = System.currentTimeMillis()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync user profile to Supabase", e)
        }

        return@withContext Result.success(newUser)
    }

    suspend fun loginWithPassword(
        identifier: String,
        password: String
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val cleanIdentifier = HtmlUtils.sanitizePostgrestValue(identifier).lowercase()
        val config = getSupabaseConfig()

        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase backend is not configured."))
        }

        try {
            val api = createApi(config)
            var resolvedEmail = cleanIdentifier
            var matchedUser: UserEntity? = null

            if (!cleanIdentifier.contains("@")) {
                try {
                    val remoteUsersByUsername = api.searchUsers(
                        usernameQuery = "eq.$cleanIdentifier",
                        apiKey = config.anonKey,
                        authHeader = "Bearer ${config.anonKey}",
                        limit = 1
                    )
                    if (remoteUsersByUsername.isNotEmpty()) {
                        matchedUser = remoteUsersByUsername.first().copy(password = "")
                        resolvedEmail = matchedUser.deviceToken ?: ""
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Username lookup failed: ${e.localizedMessage}")
                }
            }

            if (resolvedEmail.isBlank()) {
                return@withContext Result.failure(Exception("Account not found. Please check your credentials."))
            }

            val authResponse = api.loginWithPassword(
                grantType = "password",
                request = SupabasePasswordAuthRequest(email = resolvedEmail, password = password),
                apiKey = config.anonKey
            )

            if (authResponse.isSuccessful) {
                val authBody = authResponse.body()
                val authUser = authBody?.user
                if (authUser != null) {
                    saveAuthSession(authBody)
                    val bearer = getAuthHeader(config)

                    if (matchedUser == null) {
                        try {
                            val remoteUsersById = api.getUserById(
                                idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(authUser.id)}",
                                apiKey = config.anonKey,
                                authHeader = bearer
                            )
                            if (remoteUsersById.isNotEmpty()) {
                                matchedUser = remoteUsersById.first().copy(password = "")
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Post-login profile lookup skipped: ${e.localizedMessage}")
                        }
                    }

                    val finalUser = (matchedUser ?: UserEntity(
                        id = authUser.id,
                        deviceToken = resolvedEmail,
                        username = resolvedEmail.substringBefore("@"),
                        password = "",
                        isAdmin = false,
                        createdAt = isoNow()
                    )).copy(password = "")

                    userDao.replaceActiveUser(finalUser)
                    lastSyncTimestamps["profile_${finalUser.id}"] = System.currentTimeMillis()

                    // Only upsert if no public profile row existed yet
                    if (matchedUser == null) {
                        try {
                            api.createUser(
                                user = SupabaseUser.fromEntity(finalUser),
                                apiKey = config.anonKey,
                                authHeader = bearer,
                                prefer = "resolution=merge-duplicates,return=minimal",
                                onConflict = "id"
                            )
                        } catch (ex: Exception) {
                            Log.w(TAG, "Initial public profile insert skipped: ${ex.localizedMessage}")
                        }
                    }

                    return@withContext Result.success(finalUser)
                }
            } else {
                val errorBody = authResponse.errorBody()?.string() ?: ""
                Log.e(TAG, "Supabase Auth login failed: ${authResponse.code()}")
                if (authResponse.code() == 400 || errorBody.contains("invalid_credentials") || errorBody.contains("invalid_grant")) {
                    return@withContext Result.failure(Exception("Invalid email/username or password."))
                }
                return@withContext Result.failure(Exception("Login failed (${authResponse.code()}). Please try again later."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during Supabase password login", e)
            return@withContext Result.failure(Exception("Unable to reach authentication server. Please try again."))
        }

        return@withContext Result.failure(Exception("Login failed. Please try again."))
    }

    suspend fun loginWithClerk(
        clerkUser: com.clerk.user.User
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        val emailAddress = clerkUser.emailAddresses.firstOrNull()?.emailAddress ?: ""
        val username = clerkUser.username ?: emailAddress.substringBefore("@")

        val finalUser = UserEntity(
            id = clerkUser.id,
            deviceToken = emailAddress,
            username = username,
            password = "",
            isAdmin = false,
            createdAt = isoNow()
        )
        userDao.replaceActiveUser(finalUser)

        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                api.createUser(
                    user = SupabaseUser.fromEntity(finalUser),
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config),
                    prefer = "resolution=merge-duplicates,return=minimal",
                    onConflict = "id"
                )
                lastSyncTimestamps["profile_${finalUser.id}"] = System.currentTimeMillis()
            } catch (e: Exception) {
                Log.e(TAG, "Exception during Clerk user sync", e)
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
        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase integration is not configured."))
        }

        try {
            val api = createApi(config)
            val authResponse = api.loginWithIdToken(
                request = SupabaseIdTokenRequest(provider = "google", idToken = idToken),
                apiKey = config.anonKey
            )

            if (authResponse.isSuccessful) {
                val authBody = authResponse.body()
                val authUser = authBody?.user
                if (authUser != null) {
                    saveAuthSession(authBody)
                    val bearerToken = getAuthHeader(config)
                    val resolvedEmail = authUser.email ?: ""

                    var finalUser = UserEntity(
                        id = authUser.id,
                        deviceToken = resolvedEmail,
                        username = resolvedEmail.substringBefore("@"),
                        password = "",
                        isAdmin = false,
                        createdAt = null
                    )

                    try {
                        val createResponse = api.createUser(
                            user = SupabaseUser.fromEntity(finalUser),
                            apiKey = config.anonKey,
                            authHeader = bearerToken,
                            prefer = "resolution=merge-duplicates,return=representation",
                            onConflict = "id"
                        )
                        if (createResponse.isSuccessful) {
                            val returnedUser = createResponse.body()?.firstOrNull()
                            if (returnedUser != null) {
                                finalUser = finalUser.copy(
                                    username = returnedUser.username,
                                    isAdmin = returnedUser.isAdmin,
                                    createdAt = returnedUser.createdAt
                                )
                            }
                        }
                    } catch (ex: Exception) {
                        Log.w(TAG, "Google user profile sync skipped: ${ex.localizedMessage}")
                    }

                    userDao.replaceActiveUser(finalUser)
                    lastSyncTimestamps["profile_${finalUser.id}"] = System.currentTimeMillis()
                    return@withContext Result.success(finalUser)
                }
            }

            return@withContext Result.failure(Exception("Google Sign-In failed (${authResponse.code()})."))
        } catch (e: Exception) {
            Log.e(TAG, "Error during Google ID Token login", e)
            return@withContext Result.failure(Exception("Google Auth failed: ${e.localizedMessage}"))
        }
    }

    suspend fun loginWithSupabaseAccessToken(
        accessToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean
    ): Result<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase integration is not configured."))
        }

        try {
            val api = createApi(config)
            val bearerToken = "Bearer $accessToken"
            val userResponse = api.getCurrentUser(apiKey = config.anonKey, authHeader = bearerToken)

            if (userResponse.isSuccessful) {
                val authUser = userResponse.body()
                if (authUser != null) {
                    saveAccessTokenOnly(accessToken)
                    val resolvedEmail = authUser.email ?: ""
                    var matchedUser: UserEntity? = null

                    try {
                        val remoteUsersById = api.getUserById(
                            idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(authUser.id)}",
                            apiKey = config.anonKey,
                            authHeader = bearerToken
                        )
                        if (remoteUsersById.isNotEmpty()) {
                            matchedUser = remoteUsersById.first().copy(password = "")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Profile lookup by ID skipped: ${e.localizedMessage}")
                    }

                    if (matchedUser == null && resolvedEmail.isNotBlank()) {
                        try {
                            val remoteUsersByEmail = api.getUser(
                                deviceToken = "eq.${HtmlUtils.sanitizePostgrestValue(resolvedEmail)}",
                                apiKey = config.anonKey,
                                authHeader = bearerToken
                            )
                            if (remoteUsersByEmail.isNotEmpty()) {
                                matchedUser = remoteUsersByEmail.first().copy(password = "")
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Profile lookup by email skipped: ${e.localizedMessage}")
                        }
                    }

                    val finalUser = (matchedUser ?: UserEntity(
                        id = authUser.id,
                        deviceToken = resolvedEmail,
                        username = if (resolvedEmail.contains("@")) resolvedEmail.substringBefore("@") else "User",
                        password = "",
                        isAdmin = false,
                        createdAt = isoNow()
                    )).copy(password = "")

                    userDao.replaceActiveUser(finalUser)
                    lastSyncTimestamps["profile_${finalUser.id}"] = System.currentTimeMillis()

                    if (matchedUser == null) {
                        try {
                            api.createUser(
                                user = SupabaseUser.fromEntity(finalUser),
                                apiKey = config.anonKey,
                                authHeader = bearerToken,
                                prefer = "resolution=merge-duplicates,return=minimal",
                                onConflict = "id"
                            )
                        } catch (ex: Exception) {
                            Log.w(TAG, "Initial OAuth profile insert skipped: ${ex.localizedMessage}")
                        }
                    }

                    return@withContext Result.success(finalUser)
                }
            }

            return@withContext Result.failure(Exception("Supabase token validation failed (${userResponse.code()})."))
        } catch (e: Exception) {
            Log.e(TAG, "Error during loginWithSupabaseAccessToken", e)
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
        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase backend is not configured."))
        }

        try {
            val api = createApi(config)
            val verifyReq = SupabaseVerifyRequest(email = cleanEmail, token = otpCode.trim(), type = "recovery")
            var verifyRes = api.verifyOtp(verifyReq, config.anonKey)
            if (!verifyRes.isSuccessful) {
                verifyRes = api.verifyOtp(verifyReq.copy(type = "email"), config.anonKey)
            }
            if (!verifyRes.isSuccessful) {
                return@withContext Result.failure(Exception("Invalid or expired OTP code."))
            }

            val authBody = verifyRes.body()
            val tokenToUse = authBody?.accessToken
            if (tokenToUse.isNullOrBlank()) {
                return@withContext Result.failure(Exception("Failed to establish recovery session."))
            }
            saveAuthSession(authBody)

            val updateResponse = api.updateUserPassword(
                request = SupabaseUpdateUserPasswordRequest(password = newPassword),
                apiKey = config.anonKey,
                authHeader = "Bearer $tokenToUse"
            )
            if (!updateResponse.isSuccessful) {
                return@withContext Result.failure(Exception("Password update failed (${updateResponse.code()})."))
            }

            return@withContext Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "Exception during password reset", e)
            return@withContext Result.failure(e)
        }
    }

    suspend fun verifyOtpForReset(email: String, code: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim().lowercase()
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config)) {
            return@withContext Result.failure(Exception("Supabase backend is not configured."))
        }

        try {
            val api = createApi(config)
            val request = SupabaseVerifyRequest(email = cleanEmail, token = code.trim(), type = "recovery")
            val response = api.verifyOtp(request, config.anonKey)
            if (response.isSuccessful) {
                saveAuthSession(response.body())
                return@withContext Result.success(true)
            }
            val fallbackResponse = api.verifyOtp(request.copy(type = "email"), config.anonKey)
            if (fallbackResponse.isSuccessful) {
                saveAuthSession(fallbackResponse.body())
                return@withContext Result.success(true)
            }
            return@withContext Result.failure(Exception("Invalid verification code."))
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
    }

    private suspend fun getOrCreateUserForEmail(email: String, presetUserId: String? = null): UserEntity {
        val config = getSupabaseConfig()
        val id = presetUserId ?: UUID.randomUUID().toString()
        val activeUser = userDao.getActiveUser()
        if (activeUser != null && activeUser.deviceToken == email) {
            return activeUser
        }

        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val remoteUsers = api.getUser(
                    deviceToken = "eq.${HtmlUtils.sanitizePostgrestValue(email)}",
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config)
                )
                if (remoteUsers.isNotEmpty()) {
                    val user = remoteUsers.first().copy(password = "")
                    userDao.replaceActiveUser(user)
                    lastSyncTimestamps["profile_${user.id}"] = System.currentTimeMillis()
                    return user
                }
            } catch (e: Exception) {
                Log.w(TAG, "User lookup failed: ${e.localizedMessage}")
            }
        }

        val newUser = UserEntity(
            id = id,
            deviceToken = email,
            username = email.substringBefore("@"),
            password = "",
            isAdmin = false,
            createdAt = isoNow()
        )
        userDao.replaceActiveUser(newUser)

        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                api.createUser(
                    user = SupabaseUser.fromEntity(newUser),
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config),
                    prefer = "resolution=merge-duplicates,return=minimal",
                    onConflict = "id"
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to insert user on Supabase", e)
            }
        }
        return newUser
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        clearAuthSession()
        lastSyncTimestamps.clear()
        userDao.clearAllUsers()
        inboxDao.clearAllInboxes()
        messageDao.clearAllMessages()
        supportMessageDao.clearAllSupportMessages()
    }

    // --- Profile Management ---
    suspend fun updateUsername(userId: String, username: String) = withContext(Dispatchers.IO) {
        val cleanName = HtmlUtils.sanitizePostgrestValue(username)
        if (cleanName.isBlank()) return@withContext
        userDao.updateUsername(userId, cleanName)

        val config = getSupabaseConfig()
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                api.updateUsername(
                    idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(userId)}",
                    updates = mapOf("username" to cleanName),
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update username on Supabase", e)
            }
        }
    }

    suspend fun updateAdminPrivilege(userId: String, isAdmin: Boolean) = withContext(Dispatchers.IO) {
        val activeUser = userDao.getActiveUser()
        // Only an already-verified admin can toggle admin privilege on another user
        if (activeUser == null || !activeUser.isAdmin) {
            Log.w(TAG, "Blocked unauthorized admin privilege update attempt")
            return@withContext
        }
        if (activeUser.id == userId) {
            userDao.updateAdminPrivilege(userId, isAdmin)
        }

        val config = getSupabaseConfig()
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                api.updateUserAdmin(
                    idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(userId)}",
                    updates = mapOf("is_admin" to isAdmin),
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config)
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync admin privilege to Supabase", e)
            }
        }
    }

    // --- Inbox Operations (with client-side rate limiting & SecureRandom address generation) ---
    suspend fun generateNewInbox(userId: String, requestedAddress: String? = null): Result<InboxEntity> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (now - lastInboxGenerationMs < GENERATE_INBOX_COOLDOWN_MS) {
                val waitSec = ((GENERATE_INBOX_COOLDOWN_MS - (now - lastInboxGenerationMs)) / 1000L).coerceAtLeast(1L)
                return@withContext Result.failure(Exception("Please wait ${waitSec}s before creating another mailbox."))
            }

            val existingCount = inboxDao.getInboxesForUserLocal(userId).size
            if (existingCount >= MAX_INBOXES_PER_USER) {
                return@withContext Result.failure(Exception("Mailbox limit reached ($MAX_INBOXES_PER_USER). Delete an old mailbox first."))
            }

            val domain = "realmail.shop"
            val allowedChars = "abcdefghijklmnopqrstuvwxyz0123456789"
            val cleanEmail = (requestedAddress?.trim() ?: run {
                // High-entropy 12-character random local-part to prevent address guessing/enumeration
                val sb = StringBuilder(12)
                repeat(12) { sb.append(allowedChars[secureRandom.nextInt(allowedChars.length)]) }
                "$sb@$domain"
            }).lowercase()

            val updatedInbox = InboxEntity(
                id = UUID.randomUUID().toString(),
                userId = userId,
                emailAddress = cleanEmail,
                createdAt = isoNow()
            )

            val config = getSupabaseConfig()
            if (isSupabaseReady(config)) {
                try {
                    val api = createApi(config)
                    val bearer = getAuthHeader(config)
                    val response = api.createInbox(
                        inbox = updatedInbox,
                        apiKey = config.anonKey,
                        authHeader = bearer,
                        prefer = "return=representation"
                    )
                    if (response.isSuccessful) {
                        lastInboxGenerationMs = System.currentTimeMillis()
                        val savedInbox = response.body()?.firstOrNull() ?: updatedInbox
                        inboxDao.insertInbox(savedInbox)
                        return@withContext Result.success(savedInbox)
                    } else {
                        val errorMsg = response.errorBody()?.string() ?: ""
                        handleSupabaseError(response.code(), errorMsg)
                        return@withContext Result.failure(Exception("Could not create mailbox on server (${response.code()}). Check RLS policies."))
                    }
                } catch (e: Exception) {
                    handleSupabaseException(e)
                    return@withContext Result.failure(e)
                }
            }

            lastInboxGenerationMs = System.currentTimeMillis()
            inboxDao.insertInbox(updatedInbox)
            return@withContext Result.success(updatedInbox)
        }

    // Incremental, cooldown-protected inbox list sync
    suspend fun fetchInboxes(userId: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext

        val syncKey = "inboxes_$userId"
        val now = System.currentTimeMillis()
        val lastSync = lastSyncTimestamps[syncKey] ?: 0L
        if (!force && now - lastSync < INBOX_SYNC_COOLDOWN_MS) return@withContext
        if (!inFlightRequests.add(syncKey)) return@withContext

        try {
            val api = createApi(config)
            val localInboxes = inboxDao.getInboxesForUserLocal(userId)
            val latestTs = if (force || localInboxes.isEmpty()) null else inboxDao.getLatestCreatedAtForUser(userId)
            val remoteInboxes = api.getInboxes(
                userIdFilter = "eq.${HtmlUtils.sanitizePostgrestValue(userId)}",
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config),
                createdAfter = latestTs?.let { "gt.$it" }
            )
            lastSyncTimestamps[syncKey] = System.currentTimeMillis()
            if (remoteInboxes.isNotEmpty()) {
                inboxDao.insertInboxes(remoteInboxes)
            }
        } catch (e: Exception) {
            if (e !is CircuitOpenException) {
                Log.w(TAG, "Failed to sync inboxes: ${e.localizedMessage}")
                if (e is retrofit2.HttpException) {
                    handleSupabaseError(e.code(), e.response()?.errorBody()?.string() ?: "")
                }
            }
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    suspend fun deleteInbox(inboxId: String) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val bearer = getAuthHeader(config)
                val safeId = HtmlUtils.sanitizePostgrestValue(inboxId)
                api.deleteMessagesForInboxRemote(
                    inboxIdFilter = "eq.$safeId",
                    apiKey = config.anonKey,
                    authHeader = bearer
                )
                api.deleteInboxRemote(
                    idFilter = "eq.$safeId",
                    apiKey = config.anonKey,
                    authHeader = bearer
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete inbox from Supabase: ${e.localizedMessage}")
            }
        }
        inboxDao.deleteInbox(inboxId)
        messageDao.deleteMessagesForInbox(inboxId)
    }

    // --- Message Operations (Metadata-Only Incremental Sync + Lazy On-Demand HTML Body) ---

    /**
     * Fetches ONLY new message metadata (id, inbox_id, sender, subject, created_at)
     * created after the latest cached timestamp for this inbox. Omits html_content completely
     * to reduce database egress by >95%. Returns count of newly inserted messages.
     */
    suspend fun fetchMessagesForInbox(inboxId: String, force: Boolean = false): Int = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext 0

        val syncKey = "msgs_$inboxId"
        val now = System.currentTimeMillis()
        val lastSync = lastSyncTimestamps[syncKey] ?: 0L
        if (!force && now - lastSync < MESSAGE_SYNC_COOLDOWN_MS) return@withContext 0
        if (!inFlightRequests.add(syncKey)) return@withContext 0

        try {
            val api = createApi(config)
            val localCount = messageDao.getMessageIdsForInbox(inboxId).size
            val latestTs = if (force || localCount == 0) null else messageDao.getLatestCreatedAtForInbox(inboxId)
            val remoteSummaries = api.getMessageSummaries(
                inboxIdFilter = "eq.${HtmlUtils.sanitizePostgrestValue(inboxId)}",
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config),
                createdAfter = latestTs?.let { "gt.$it" },
                limit = 30
            )
            lastSyncTimestamps[syncKey] = System.currentTimeMillis()
            if (remoteSummaries.isNotEmpty()) {
                // Uses IGNORE conflict strategy so already-cached htmlContent bodies are preserved
                messageDao.insertMessageSummaries(remoteSummaries)
            }
            return@withContext remoteSummaries.size
        } catch (e: Exception) {
            if (e !is CircuitOpenException) {
                Log.w(TAG, "Failed to sync message summaries: ${e.localizedMessage}")
                if (e is retrofit2.HttpException) {
                    handleSupabaseError(e.code(), e.response()?.errorBody()?.string() ?: "")
                }
            }
            return@withContext 0
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    /**
     * Batched, incremental, metadata-only check across multiple inboxes in ONE single PostgREST query.
     * Used by EmailPollingWorker (hourly) instead of looping N full-body queries.
     */
    suspend fun fetchNewMessageSummariesBatch(inboxIds: List<String>): List<MessageEntity> =
        withContext(Dispatchers.IO) {
            if (inboxIds.isEmpty()) return@withContext emptyList()
            val config = getSupabaseConfig()
            if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext emptyList()

            val syncKey = "msgs_batch"
            if (!inFlightRequests.add(syncKey)) return@withContext emptyList()

            try {
                val safeIds = inboxIds.take(25).map { HtmlUtils.sanitizePostgrestValue(it) }.filter { it.isNotBlank() }
                if (safeIds.isEmpty()) return@withContext emptyList()

                val latestTs = messageDao.getLatestCreatedAtForInboxes(safeIds)
                val api = createApi(config)
                val remoteSummaries = api.getMessageSummaries(
                    inboxIdFilter = "in.(${safeIds.joinToString(",")})",
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config),
                    createdAfter = latestTs?.let { "gt.$it" },
                    limit = 20
                )
                if (remoteSummaries.isNotEmpty()) {
                    messageDao.insertMessageSummaries(remoteSummaries)
                }
                // Only notify if we already had a baseline timestamp (avoid flooding on first install)
                return@withContext if (latestTs != null) remoteSummaries else emptyList()
            } catch (e: Exception) {
                if (e !is CircuitOpenException) {
                    Log.w(TAG, "Batch message sync error: ${e.localizedMessage}")
                }
                return@withContext emptyList()
            } finally {
                inFlightRequests.remove(syncKey)
            }
        }

    /**
     * On-demand HTML body loader. Returns cached local htmlContent immediately (0 bytes egress).
     * Only queries Supabase for the single message's html_content if not yet cached locally.
     */
    suspend fun fetchMessageBodyIfNeeded(messageId: String): MessageEntity? = withContext(Dispatchers.IO) {
        val localMsg = messageDao.getMessageById(messageId)
        if (localMsg != null && !localMsg.htmlContent.isNullOrEmpty()) {
            return@withContext localMsg
        }

        val config = getSupabaseConfig()
        if (!isSupabaseReady(config)) return@withContext localMsg

        val syncKey = "body_$messageId"
        if (!inFlightRequests.add(syncKey)) return@withContext localMsg

        try {
            val api = createApi(config)
            val rows = api.getMessageBodyById(
                idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(messageId)}",
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config)
            )
            val body = rows.firstOrNull()?.htmlContent ?: ""
            messageDao.updateMessageBody(messageId, body)
            return@withContext messageDao.getMessageById(messageId) ?: localMsg?.copy(htmlContent = body)
        } catch (e: Exception) {
            handleSupabaseException(e)
            return@withContext localMsg
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    // --- System Reset ---
    suspend fun clearLocalCache() = withContext(Dispatchers.IO) {
        lastSyncTimestamps.clear()
        userDao.clearAllUsers()
        inboxDao.clearAllInboxes()
        messageDao.clearAllMessages()
    }

    // --- Paginated Admin Queries (NO while(hasMore) full-table scans!) ---
    suspend fun searchUsers(query: String, page: Int = 0): List<UserEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (isSupabaseReady(config) && !EgressMonitor.isCircuitOpen()) {
            try {
                val api = createApi(config)
                val bearer = getAuthHeader(config)
                val offset = (page.coerceAtLeast(0)) * PAGE_SIZE
                val safeQuery = HtmlUtils.sanitizePostgrestValue(query)
                return@withContext if (safeQuery.isBlank()) {
                    api.getAllUsers(config.anonKey, bearer, limit = PAGE_SIZE, offset = offset)
                } else {
                    api.searchUsers("ilike.%$safeQuery%", config.anonKey, bearer, limit = PAGE_SIZE, offset = offset)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Admin user search fallback: ${e.localizedMessage}")
                if (e is retrofit2.HttpException) {
                    handleSupabaseError(e.code(), e.response()?.errorBody()?.string() ?: "")
                }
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
        val cleanIdentifier = HtmlUtils.sanitizePostgrestValue(targetUsername)
        if (cleanIdentifier.isBlank()) return@withContext false
        val isEmail = cleanIdentifier.contains("@")

        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val bearer = getAuthHeader(config)
                val matchedUsers = if (isEmail) {
                    api.getUser("eq.$cleanIdentifier", config.anonKey, bearer)
                } else {
                    api.searchUsers("eq.$cleanIdentifier", config.anonKey, bearer, limit = 1)
                }
                if (matchedUsers.isNotEmpty()) {
                    targetUser = matchedUsers.first()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to find target user on Supabase", e)
            }
        }

        if (targetUser == null) {
            targetUser = userDao.getUserByIdentifier(cleanIdentifier)
        }
        if (targetUser == null) return@withContext false

        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val bearer = getAuthHeader(config)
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
                            authHeader = bearer
                        )
                        rpcSuccess = rpcResponse.isSuccessful
                    } catch (rpcEx: Exception) {
                        Log.w(TAG, "Transfer RPC unavailable, falling back to PATCH")
                    }
                }

                if (!rpcSuccess) {
                    val patchRes = api.updateInboxOwner(
                        inboxIdFilter = "eq.${HtmlUtils.sanitizePostgrestValue(inboxId)}",
                        updates = mapOf("user_id" to targetUser.id),
                        apiKey = config.anonKey,
                        authHeader = bearer
                    )
                    if (!patchRes.isSuccessful) return@withContext false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to transfer inbox on Supabase", e)
                return@withContext false
            }
        }

        inboxDao.deleteInbox(inboxId)
        messageDao.deleteMessagesForInbox(inboxId)
        return@withContext true
    }

    suspend fun transferInboxByAddress(emailAddress: String, targetUsername: String): Boolean =
        withContext(Dispatchers.IO) {
            val config = getSupabaseConfig()
            val safeEmail = HtmlUtils.sanitizePostgrestValue(emailAddress)
            if (safeEmail.isBlank()) return@withContext false

            var inboxToTransfer: InboxEntity? = null
            if (isSupabaseReady(config)) {
                try {
                    val api = createApi(config)
                    val inboxes = api.getInboxesByAddress("eq.$safeEmail", config.anonKey, getAuthHeader(config))
                    if (inboxes.isNotEmpty()) {
                        inboxToTransfer = inboxes.first()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to find inbox by address on Supabase", e)
                }
            }

            if (inboxToTransfer == null) {
                inboxToTransfer = inboxDao.getInboxByAddress(safeEmail)
            }
            if (inboxToTransfer == null) return@withContext false

            return@withContext transferInbox(inboxToTransfer.id, targetUsername)
        }

    // --- Global Admin Operations (Paginated, NO local Room pollution, NO html_content) ---
    suspend fun getAllInboxesGlobal(page: Int = 0): List<InboxEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (isSupabaseReady(config) && !EgressMonitor.isCircuitOpen()) {
            try {
                val api = createApi(config)
                val offset = page.coerceAtLeast(0) * PAGE_SIZE
                // Do NOT insert global admin inboxes into local inboxDao (prevents cross-user polling leaks)
                return@withContext api.getAllInboxes(
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config),
                    limit = PAGE_SIZE,
                    offset = offset
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch global inboxes page $page: ${e.localizedMessage}")
                if (e is retrofit2.HttpException) {
                    handleSupabaseError(e.code(), e.response()?.errorBody()?.string() ?: "")
                }
            }
        }
        return@withContext emptyList()
    }

    suspend fun getAllMessagesGlobal(page: Int = 0): List<MessageEntity> = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (isSupabaseReady(config) && !EgressMonitor.isCircuitOpen()) {
            try {
                val api = createApi(config)
                val offset = page.coerceAtLeast(0) * PAGE_SIZE
                // Fetches metadata summaries ONLY (omits html_content) and does not pollute local messageDao
                return@withContext api.getAllMessageSummaries(
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config),
                    limit = PAGE_SIZE,
                    offset = offset
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to fetch global messages page $page: ${e.localizedMessage}")
                if (e is retrofit2.HttpException) {
                    handleSupabaseError(e.code(), e.response()?.errorBody()?.string() ?: "")
                }
            }
        }
        return@withContext emptyList()
    }

    suspend fun deleteInboxGlobal(inboxId: String): Boolean = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        var success = true
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val bearer = getAuthHeader(config)
                val safeId = HtmlUtils.sanitizePostgrestValue(inboxId)
                api.deleteMessagesForInboxRemote("eq.$safeId", config.anonKey, bearer)
                val response = api.deleteInboxRemote("eq.$safeId", config.anonKey, bearer)
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete inbox remotely", e)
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
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val response = api.deleteMessageRemote(
                    idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(messageId)}",
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config)
                )
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete message remotely", e)
                success = false
            }
        }
        messageDao.deleteMessage(messageId)
        return@withContext success
    }

    // --- Support Messages Logic (throttled & minimal-return writes) ---
    fun getSupportMessagesForUser(userId: String): Flow<List<SupportMessageEntity>> =
        supportMessageDao.getSupportMessagesForUserFlow(userId)

    fun getAllSupportMessages(): Flow<List<SupportMessageEntity>> =
        supportMessageDao.getAllSupportMessagesFlow()

    suspend fun fetchSupportMessages(userId: String, force: Boolean = false) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext

        val syncKey = "support_$userId"
        val now = System.currentTimeMillis()
        val lastSync = lastSyncTimestamps[syncKey] ?: 0L
        if (!force && now - lastSync < SUPPORT_SYNC_COOLDOWN_MS) return@withContext
        if (!inFlightRequests.add(syncKey)) return@withContext

        try {
            val api = createApi(config)
            val remoteMessages = api.getSupportMessages(
                userIdFilter = "eq.${HtmlUtils.sanitizePostgrestValue(userId)}",
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config),
                limit = 30
            )
            lastSyncTimestamps[syncKey] = System.currentTimeMillis()
            if (remoteMessages.isNotEmpty()) {
                supportMessageDao.insertSupportMessages(remoteMessages)
            }
        } catch (e: Exception) {
            if (e !is CircuitOpenException) {
                Log.w(TAG, "Failed to sync support messages: ${e.localizedMessage}")
            }
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    suspend fun fetchAllSupportMessages(force: Boolean = false) = withContext(Dispatchers.IO) {
        val config = getSupabaseConfig()
        if (!isSupabaseReady(config) || EgressMonitor.isCircuitOpen()) return@withContext

        val syncKey = "support_all"
        val now = System.currentTimeMillis()
        val lastSync = lastSyncTimestamps[syncKey] ?: 0L
        if (!force && now - lastSync < SUPPORT_SYNC_COOLDOWN_MS) return@withContext
        if (!inFlightRequests.add(syncKey)) return@withContext

        try {
            val api = createApi(config)
            val remoteMessages = api.getAllSupportMessages(
                apiKey = config.anonKey,
                authHeader = getAuthHeader(config),
                limit = 30
            )
            lastSyncTimestamps[syncKey] = System.currentTimeMillis()
            if (remoteMessages.isNotEmpty()) {
                supportMessageDao.insertSupportMessages(remoteMessages)
            }
        } catch (e: Exception) {
            if (e !is CircuitOpenException) {
                Log.w(TAG, "Failed to sync all support messages: ${e.localizedMessage}")
            }
        } finally {
            inFlightRequests.remove(syncKey)
        }
    }

    suspend fun sendSupportMessage(userId: String, senderUsername: String, messageText: String): Boolean =
        withContext(Dispatchers.IO) {
            val newMessage = SupportMessageEntity(
                id = UUID.randomUUID().toString(),
                userId = userId,
                senderUsername = senderUsername,
                messageText = messageText.take(2000),
                replyText = null,
                createdAt = isoNow(),
                repliedAt = null,
                isReplied = false
            )

            val config = getSupabaseConfig()
            var success = true
            if (isSupabaseReady(config)) {
                try {
                    val api = createApi(config)
                    val response = api.createSupportMessage(
                        message = newMessage,
                        apiKey = config.anonKey,
                        authHeader = getAuthHeader(config)
                    )
                    success = response.isSuccessful
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to send support message", e)
                    success = false
                }
            }

            // Always insert locally so UI updates immediately without needing a redundant full refetch
            supportMessageDao.insertSupportMessage(newMessage)
            return@withContext success
        }

    suspend fun replySupportMessage(messageId: String, replyText: String): Boolean = withContext(Dispatchers.IO) {
        val isoTimestamp = isoNow()
        val updates = SupportReplyRequest(
            replyText = replyText.take(2000),
            repliedAt = isoTimestamp,
            isReplied = true
        )

        val config = getSupabaseConfig()
        var success = true
        if (isSupabaseReady(config)) {
            try {
                val api = createApi(config)
                val response = api.replyToSupportMessage(
                    idFilter = "eq.${HtmlUtils.sanitizePostgrestValue(messageId)}",
                    updates = updates,
                    apiKey = config.anonKey,
                    authHeader = getAuthHeader(config)
                )
                success = response.isSuccessful
            } catch (e: Exception) {
                Log.e(TAG, "Failed to reply support message on Supabase", e)
                success = false
            }
        }

        // Update single row locally instead of re-fetching the entire support_messages table
        if (success) {
            supportMessageDao.updateReplyLocal(messageId, updates.replyText, isoTimestamp)
        }
        return@withContext success
    }
}
