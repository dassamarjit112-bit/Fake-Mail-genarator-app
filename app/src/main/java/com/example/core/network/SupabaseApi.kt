package com.example.core.network

import com.example.core.data.UserEntity
import com.example.core.data.SupabaseUser
import com.example.core.data.InboxEntity
import com.example.core.data.MessageEntity
import com.example.core.data.SupportMessageEntity
import com.example.core.data.SupportReplyRequest
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.*

interface SupabaseApi {
    @GET("rest/v1/users")
    suspend fun getUser(
        @Query("device_token") deviceToken: String,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): List<UserEntity>

    @GET("rest/v1/users")
    suspend fun getUserById(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): List<UserEntity>

    @POST("rest/v1/users")
    suspend fun createUser(
        @Body user: SupabaseUser,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation",
        @Query("on_conflict") onConflict: String? = null
    ): retrofit2.Response<List<UserEntity>>

    @PATCH("rest/v1/users")
    suspend fun updateUsername(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Body updates: Map<String, String>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    )

    @PATCH("rest/v1/users")
    suspend fun updateUserAdmin(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Body updates: Map<String, Boolean>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    )

    @GET("rest/v1/inboxes")
    suspend fun getInboxes(
        @Query("user_id") userIdFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): List<InboxEntity>

    @GET("rest/v1/inboxes")
    suspend fun getInboxesByAddress(
        @Query("email_address") emailAddressFilter: String, // format: "eq.address"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): List<InboxEntity>

    @POST("rest/v1/inboxes")
    suspend fun createInbox(
        @Body inbox: InboxEntity,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation",
        @Query("on_conflict") onConflict: String? = null
    ): retrofit2.Response<List<InboxEntity>>

    @PATCH("rest/v1/inboxes")
    suspend fun updateInboxOwner(
        @Query("id") inboxIdFilter: String, // format: "eq.UUID"
        @Body updates: Map<String, String>, // e.g. mapOf("user_id" to "new_owner_id")
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    )

    @GET("rest/v1/users")
    suspend fun getAllUsers(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Range") rangeHeader: String? = null
    ): List<UserEntity>

    @GET("rest/v1/users")
    suspend fun searchUsers(
        @Query("username") usernameQuery: String, // format: "ilike.%searchTerm%" or "eq.username"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Range") rangeHeader: String? = null
    ): List<UserEntity>

    @GET("rest/v1/inboxes")
    suspend fun getAllInboxes(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Range") rangeHeader: String? = null
    ): List<InboxEntity>

    @DELETE("rest/v1/inboxes")
    suspend fun deleteInboxRemote(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @GET("rest/v1/messages")
    suspend fun getMessages(
        @Query("inbox_id") inboxIdFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): List<MessageEntity>

    @GET("rest/v1/messages")
    suspend fun getAllMessages(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Range") rangeHeader: String? = null
    ): List<MessageEntity>

    @DELETE("rest/v1/messages")
    suspend fun deleteMessageRemote(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @DELETE("rest/v1/messages")
    suspend fun deleteMessagesForInboxRemote(
        @Query("inbox_id") inboxIdFilter: String, // format: "eq.UUID"
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @POST("rest/v1/messages")
    suspend fun createMessage(
        @Body message: MessageEntity,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation",
        @Query("on_conflict") onConflict: String? = null
    ): retrofit2.Response<List<MessageEntity>>

    @POST("rest/v1/rpc/transfer_mailbox_ownership")
    suspend fun transferMailboxOwnershipRpc(
        @Body payload: Map<String, String>,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @GET("rest/v1/support_messages")
    suspend fun getSupportMessages(
        @Query("user_id") userIdFilter: String?,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("order") order: String = "created_at.desc"
    ): List<SupportMessageEntity>

    @GET("rest/v1/support_messages")
    suspend fun getAllSupportMessages(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Query("order") order: String = "created_at.desc"
    ): List<SupportMessageEntity>

    @POST("rest/v1/support_messages")
    suspend fun createSupportMessage(
        @Body message: SupportMessageEntity,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String,
        @Header("Prefer") prefer: String = "return=representation"
    ): retrofit2.Response<List<SupportMessageEntity>>

    @PATCH("rest/v1/support_messages")
    suspend fun replyToSupportMessage(
        @Query("id") idFilter: String, // format: "eq.UUID"
        @Body updates: SupportReplyRequest,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @POST("auth/v1/otp")
    suspend fun sendOtp(
        @Body request: SupabaseOtpRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<Unit>

    @POST("auth/v1/verify")
    suspend fun verifyOtp(
        @Body request: SupabaseVerifyRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/signup")
    suspend fun signUpWithPassword(
        @Body request: SupabasePasswordAuthRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/token")
    suspend fun loginWithPassword(
        @Query("grant_type") grantType: String = "password",
        @Body request: SupabasePasswordAuthRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<SupabaseAuthResponse>

    @POST("auth/v1/token")
    suspend fun loginWithIdToken(
        @Query("grant_type") grantType: String = "id_token",
        @Body request: SupabaseIdTokenRequest,
        @Header("apikey") apiKey: String
    ): retrofit2.Response<SupabaseAuthResponse>

    @PUT("auth/v1/user")
    suspend fun updateUserPassword(
        @Body request: SupabaseUpdateUserPasswordRequest,
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<Unit>

    @GET("auth/v1/user")
    suspend fun getCurrentUser(
        @Header("apikey") apiKey: String,
        @Header("Authorization") authHeader: String
    ): retrofit2.Response<SupabaseAuthUser>

    companion object {
        private var cachedService: SupabaseApi? = null
        private var cachedUrl: String? = null
        private var cachedClient: OkHttpClient? = null

        @Synchronized
        fun createService(baseUrl: String): SupabaseApi {
            val cleanUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            
            if (cachedService != null && cachedUrl == cleanUrl) {
                return cachedService!!
            }

            if (cachedClient == null) {
                val logging = HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.HEADERS
                }
                cachedClient = OkHttpClient.Builder()
                    .addInterceptor(logging)
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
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

