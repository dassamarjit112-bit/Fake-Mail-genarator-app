package com.example.core.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

// --- Room Database Entities ---

@Entity(tableName = "users")
@JsonClass(generateAdapter = true)
data class UserEntity(
    @PrimaryKey val id: String,
    @Json(name = "device_token") val deviceToken: String? = "",
    val username: String = "Guest",
    val password: String = "",
    @Json(name = "is_admin") val isAdmin: Boolean = false,
    @Json(name = "created_at") val createdAt: String? = null
)

@JsonClass(generateAdapter = true)
data class SupabaseUser(
    val id: String,
    @Json(name = "device_token") val deviceToken: String? = "",
    val username: String,
    @Json(name = "is_admin") val isAdmin: Boolean,
    @Json(name = "created_at") val createdAt: String?
) {
    companion object {
        fun fromEntity(entity: UserEntity) = SupabaseUser(
            id = entity.id,
            deviceToken = entity.deviceToken ?: "",
            username = entity.username,
            isAdmin = entity.isAdmin,
            createdAt = entity.createdAt
        )
    }
}

@Entity(tableName = "inboxes")
@JsonClass(generateAdapter = true)
data class InboxEntity(
    @PrimaryKey val id: String,
    @Json(name = "user_id") val userId: String,
    @Json(name = "email_address") val emailAddress: String,
    @Json(name = "created_at") val createdAt: String? = null
)

@Entity(tableName = "messages")
@JsonClass(generateAdapter = true)
data class MessageEntity(
    @PrimaryKey val id: String,
    @Json(name = "inbox_id") val inboxId: String,
    val sender: String? = null,
    val subject: String? = null,
    @Json(name = "html_content") val htmlContent: String? = null,
    @Json(name = "created_at") val createdAt: String? = null
)

@Entity(tableName = "support_messages")
@JsonClass(generateAdapter = true)
data class SupportMessageEntity(
    @PrimaryKey val id: String,
    @Json(name = "user_id") val userId: String,
    @Json(name = "sender_username") val senderUsername: String,
    @Json(name = "message_text") val messageText: String,
    @Json(name = "reply_text") val replyText: String? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "replied_at") val repliedAt: String? = null,
    @Json(name = "is_replied") val isReplied: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SupportReplyRequest(
    @Json(name = "reply_text") val replyText: String,
    @Json(name = "replied_at") val repliedAt: String,
    @Json(name = "is_replied") val isReplied: Boolean = true
)

// --- Helper class for updating credentials ---
data class SupabaseConfig(
    val url: String = "",
    val anonKey: String = "",
    val isSupabaseEnabled: Boolean = false,
    val googleClientId: String = ""
)
