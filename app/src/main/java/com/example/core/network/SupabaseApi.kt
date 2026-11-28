package com.example.core.network

import android.content.Context
import com.example.BuildConfig
import com.example.core.data.InboxEntity
import com.example.core.data.MessageEntity
import com.example.core.data.SupabaseUser
import com.example.core.data.SupportMessageEntity
import com.example.core.data.SupportReplyRequest
import com.example.core.data.UserEntity
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.*
import java.io.File
import java.util.concurrent.TimeUnit

interface SupabaseApi {

    companion object {
        const val USER_COLUMNS = "id,device_token,username,is_admin,created_at"
        const val INBOX_COLUMNS = "id,user_id,email_address,created_at"
        // Metadata-only projection: omits heavy html_content column to cut list/poll egress by >95%
        const val MESSAGE_SUMMARY_COLUMNS = "id,inbox_id,sender,subject,created_at"
        const val MESSAGE_BODY_COLUMNS = "id,inbox_id,html_content"
        const val SUPPORT_COLUMNS = "id,user_id,sender_username,message_text,reply_text,created_at,replied_at,is_replied"

        private var cachedService: SupabaseApi? = null
        private var cachedUrl: String? = null
        private var cachedClient: OkHttpClient? = null

        @Synchronized
        fun createService(baseUrl: String, context: Context? = null): SupabaseApi {
            val cleanUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"

            if (cachedService != null && cachedUrl == cleanUrl) {
                return cachedService!!
            }

            if (cachedClient == null) {
                val builder = OkHttpClient.Builder()
                    .addInterceptor(EgressMonitor.createInterceptor())
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .writeTimeout(12, TimeUnit.SECONDS)

                if (context != null) {
                    val cacheDir = File(context.applicationContext.cacheDir, "supabase_http_cache")
                    builder.cache(Cache(cacheDir, 5L * 1024L * 1024L))
                }

                // Log headers ONLY in debug builds and redact sensitive auth credentials
                if (BuildConfig.DEBUG) {
                    val logging = HttpLoggingInterceptor().apply {
                        level = HttpLoggingInterceptor.Level.BASIC
                        redactHeader("Authorization")
                        redactHeader("apikey")
                    }
                    builder.addInterceptor(logging)
                }

                cachedClient = builder.build()
            }

            val service = Retrofit.Builder()
                .baseUrl(cleanUrl)
                .addConverterFactory(MoshiConverterFactory.create())
                .client(cachedClient!!)
                .build()
                .create(SupabaseApi::class.java)

            cachedService = service
            cachedUrl = cleanUrl
            return service
        }
    }

    // --- Users ---
    @GET("rest/v1/users")
    suspend fun getUser(
        @Query("device_token") deviceToken: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = USER_COLUMNS,
        @Query("limit") limit: Int = 1
    ): List<UserEntity>

    @GET("rest/v1/users")
    suspend fun getUserById(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = USER_COLUMNS,
        @Query("limit") limit: Int = 1
    ): List<UserEntity>

    @POST("rest/v1/users")
    suspend fun createUser(
        @Body user: SupabaseUser,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation",
        @Query("on_conflict") onConflict: String? = null,
        @Query("select") select: String = USER_COLUMNS
    ): retrofit2.Response<List<UserEntity>>

    @PATCH("rest/v1/users")
    suspend fun updateUsername(
        @Query("id") idFilter: String,
        @Body updates: Map<String, String>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @PATCH("rest/v1/users")
    suspend fun updateUserAdmin(
        @Query("id") idFilter: String,
        @Body updates: Map<String, Boolean>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @GET("rest/v1/users")
    suspend fun getAllUsers(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = USER_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 25,
        @Query("offset") offset: Int = 0
    ): List<UserEntity>

    @GET("rest/v1/users")
    suspend fun searchUsers(
        @Query("username") usernameQuery: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = USER_COLUMNS,
        @Query("limit") limit: Int = 25,
        @Query("offset") offset: Int = 0
    ): List<UserEntity>

    // --- Inboxes ---
    @GET("rest/v1/inboxes")
    suspend fun getInboxes(
        @Query("user_id") userIdFilter: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = INBOX_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 50,
        @Query("created_at") createdAfter: String? = null
    ): List<InboxEntity>

    @GET("rest/v1/inboxes")
    suspend fun getInboxesByAddress(
        @Query("email_address") emailAddressFilter: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = INBOX_COLUMNS,
        @Query("limit") limit: Int = 1
    ): List<InboxEntity>

    @GET("rest/v1/inboxes")
    suspend fun getAllInboxes(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = INBOX_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 25,
        @Query("offset") offset: Int = 0
    ): List<InboxEntity>

    @POST("rest/v1/inboxes")
    suspend fun createInbox(
        @Body inbox: InboxEntity,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation",
        @Query("on_conflict") onConflict: String? = null,
        @Query("select") select: String = INBOX_COLUMNS
    ): retrofit2.Response<List<InboxEntity>>

    @PATCH("rest/v1/inboxes")
    suspend fun updateInboxOwner(
        @Query("id") inboxIdFilter: String,
        @Body updates: Map<String, String>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @DELETE("rest/v1/inboxes")
    suspend fun deleteInboxRemote(
        @Query("id") idFilter: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    // --- Messages (Split into lightweight metadata summaries + on-demand HTML body) ---
    @GET("rest/v1/messages")
    suspend fun getMessageSummaries(
        @Query("inbox_id") inboxIdFilter: String, // "eq.UUID" or "in.(id1,id2)"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = MESSAGE_SUMMARY_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 30,
        @Query("created_at") createdAfter: String? = null // e.g. "gt.2026-07-25T10:00:00Z"
    ): List<MessageEntity>

    @GET("rest/v1/messages")
    suspend fun getMessageBodyById(
        @Query("id") idFilter: String, // "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = MESSAGE_BODY_COLUMNS,
        @Query("limit") limit: Int = 1,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): List<MessageEntity>

    @GET("rest/v1/messages")
    suspend fun getAllMessageSummaries(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = MESSAGE_SUMMARY_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 25,
        @Query("offset") offset: Int = 0
    ): List<MessageEntity>

    @DELETE("rest/v1/messages")
    suspend fun deleteMessageRemote(
        @Query("id") idFilter: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @DELETE("rest/v1/messages")
    suspend fun deleteMessagesForInboxRemote(
        @Query("inbox_id") inboxIdFilter: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @POST("rest/v1/rpc/transfer_mailbox_ownership")
    suspend fun transferMailboxOwnershipRpc(
        @Body payload: Map<String, String>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    // --- Support Messages ---
    @GET("rest/v1/support_messages")
    suspend fun getSupportMessages(
        @Query("user_id") userIdFilter: String?,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = SUPPORT_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 30
    ): List<SupportMessageEntity>

    @GET("rest/v1/support_messages")
    suspend fun getAllSupportMessages(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("select") select: String = SUPPORT_COLUMNS,
        @Query("order") order: String = "created_at.desc",
        @Query("limit") limit: Int = 30,
        @Query("offset") offset: Int = 0
    ): List<SupportMessageEntity>

    @POST("rest/v1/support_messages")
    suspend fun createSupportMessage(
        @Body message: SupportMessageEntity,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    @PATCH("rest/v1/support_messages")
    suspend fun replyToSupportMessage(
        @Query("id") idFilter: String,
        @Body updates: SupportReplyRequest,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=minimal"
    ): retrofit2.Response<Unit>

    // --- Auth ---
    @POST("auth/v1/otp")
    suspend fun sendOtp(
        @Body request: SupabaseOtpRequest,
        @Header("apikey") apiKey: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<Unit>

    @POST("auth/v1/verify")
    suspend fun verifyOtp(
        @Body request: SupabaseVerifyRequest,
        @Header("apikey") apiKey: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/signup")
    suspend fun signUpWithPassword(
        @Body request: SupabasePasswordAuthRequest,
        @Header("apikey") apiKey: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/token")
    suspend fun loginWithPassword(
        @Query("grant_type") grantType: String = "password",
        @Body request: SupabasePasswordAuthRequest,
        @Header("apikey") apiKey: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/token")
    suspend fun loginWithIdToken(
        @Query("grant_type") grantType: String = "id_token",
        @Body request: SupabaseIdTokenRequest,
        @Header("apikey") apiKey: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/token")
    suspend fun refreshSession(
        @Query("grant_type") grantType: String = "refresh_token",
        @Body request: SupabaseRefreshTokenRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<SupabaseAuthResponse>

    @PUT("auth/v1/user")
    suspend fun updateUserPassword(
        @Body request: SupabaseUpdateUserPasswordRequest,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<Unit>

    @GET("auth/v1/user")
    suspend fun getCurrentUser(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("X-User-Initiated") userInitiated: String = "true"
    ): retrofit2.Response<SupabaseAuthUser>
}

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseOtpRequest(
    val email: String,
    @com.squareup.moshi.Json(name = "create_user") val createUser: Boolean = true
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseVerifyRequest(
    val email: String,
    val token: String,
    val type: String = "email"
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseAuthResponse(
    @com.squareup.moshi.Json(name = "access_token") val accessToken: String?,
    @com.squareup.moshi.Json(name = "refresh_token") val refreshToken: String?,
    @com.squareup.moshi.Json(name = "expires_in") val expiresIn: Long?,
    val user: SupabaseAuthUser?
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseAuthUser(
    val id: String,
    val email: String?
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabasePasswordAuthRequest(
    val email: String,
    val password: String,
    val data: Map<String, String>? = null
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseUpdateUserPasswordRequest(
    val password: String
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseIdTokenRequest(
    val provider: String = "google",
    @com.squareup.moshi.Json(name = "id_token") val idToken: String,
    @com.squareup.moshi.Json(name = "nonce") val nonce: String? = null
)

@com.squareup.moshi.JsonClass(generateAdapter = true)
data class SupabaseRefreshTokenRequest(
    @com.squareup.moshi.Json(name = "refresh_token") val refreshToken: String
)
