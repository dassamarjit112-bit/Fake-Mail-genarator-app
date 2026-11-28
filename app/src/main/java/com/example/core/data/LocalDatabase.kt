package com.example.core.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Query("SELECT * FROM users LIMIT 1")
    fun getActiveUserFlow(): Flow<UserEntity?>

    @Query("SELECT * FROM users LIMIT 1")
    suspend fun getActiveUser(): UserEntity?

    @Query("SELECT * FROM users WHERE username = :username LIMIT 1")
    suspend fun getUserByUsername(username: String): UserEntity?

    @Query("SELECT * FROM users WHERE username = :identifier OR deviceToken = :identifier LIMIT 1")
    suspend fun getUserByIdentifier(identifier: String): UserEntity?

    @Query("SELECT * FROM users WHERE id = :userId LIMIT 1")
    suspend fun getUserById(userId: String): UserEntity?

    @Query("SELECT * FROM users ORDER BY username ASC")
    suspend fun getAllUsersLocal(): List<UserEntity>

    @Query("SELECT * FROM users WHERE username LIKE :query ORDER BY username ASC")
    suspend fun searchUsersLocal(query: String): List<UserEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUser(user: UserEntity)

    @Query("UPDATE users SET username = :username WHERE id = :userId")
    suspend fun updateUsername(userId: String, username: String)

    @Query("UPDATE users SET isAdmin = :isAdmin WHERE id = :userId")
    suspend fun updateAdminPrivilege(userId: String, isAdmin: Boolean)

    @Query("DELETE FROM users")
    suspend fun clearAllUsers()

    @Transaction
    suspend fun replaceActiveUser(user: UserEntity) {
        clearAllUsers()
        insertUser(user)
    }
}

@Dao
interface InboxDao {
    @Query("SELECT * FROM inboxes WHERE userId = :userId ORDER BY createdAt DESC")
    fun getInboxesForUser(userId: String): Flow<List<InboxEntity>>

    @Query("SELECT * FROM inboxes WHERE userId = :userId ORDER BY createdAt DESC")
    suspend fun getInboxesForUserLocal(userId: String): List<InboxEntity>

    @Query("SELECT MAX(createdAt) FROM inboxes WHERE userId = :userId")
    suspend fun getLatestCreatedAtForUser(userId: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInbox(inbox: InboxEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInboxes(inboxes: List<InboxEntity>)

    @Query("UPDATE inboxes SET userId = :newUserId WHERE id = :inboxId")
    suspend fun updateInboxOwner(inboxId: String, newUserId: String)

    @Query("SELECT * FROM inboxes WHERE emailAddress = :address LIMIT 1")
    suspend fun getInboxByAddress(address: String): InboxEntity?

    @Query("SELECT * FROM inboxes WHERE id = :inboxId LIMIT 1")
    suspend fun getInboxById(inboxId: String): InboxEntity?

    @Query("SELECT * FROM inboxes ORDER BY createdAt DESC")
    suspend fun getAllInboxesLocal(): List<InboxEntity>

    @Query("DELETE FROM inboxes WHERE id = :inboxId")
    suspend fun deleteInbox(inboxId: String)

    @Query("DELETE FROM inboxes")
    suspend fun clearAllInboxes()
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE inboxId = :inboxId ORDER BY createdAt DESC")
    fun getMessagesForInbox(inboxId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :messageId LIMIT 1")
    suspend fun getMessageById(messageId: String): MessageEntity?

    @Query("SELECT id FROM messages WHERE inboxId = :inboxId")
    suspend fun getMessageIdsForInbox(inboxId: String): List<String>

    @Query("SELECT MAX(createdAt) FROM messages WHERE inboxId = :inboxId")
    suspend fun getLatestCreatedAtForInbox(inboxId: String): String?

    @Query("SELECT MAX(createdAt) FROM messages WHERE inboxId IN (:inboxIds)")
    suspend fun getLatestCreatedAtForInboxes(inboxIds: List<String>): String?

    @Query("UPDATE messages SET htmlContent = :htmlContent WHERE id = :messageId")
    suspend fun updateMessageBody(messageId: String, htmlContent: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    // Preserves already-downloaded htmlContent when syncing metadata-only summaries
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageSummaries(messages: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE inboxId = :inboxId")
    suspend fun deleteMessagesForInbox(inboxId: String)

    @Query("DELETE FROM messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: String)

    @Query("SELECT * FROM messages ORDER BY createdAt DESC")
    suspend fun getAllMessagesLocal(): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY createdAt DESC")
    fun getAllMessagesLocalFlow(): Flow<List<MessageEntity>>

    @Query("DELETE FROM messages")
    suspend fun clearAllMessages()
}

@Dao
interface SupportMessageDao {
    @Query("SELECT * FROM support_messages ORDER BY createdAt DESC")
    fun getAllSupportMessagesFlow(): Flow<List<SupportMessageEntity>>

    @Query("SELECT * FROM support_messages WHERE userId = :userId ORDER BY createdAt DESC")
    fun getSupportMessagesForUserFlow(userId: String): Flow<List<SupportMessageEntity>>

    @Query("UPDATE support_messages SET replyText = :replyText, repliedAt = :repliedAt, isReplied = 1 WHERE id = :messageId")
    suspend fun updateReplyLocal(messageId: String, replyText: String, repliedAt: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSupportMessages(messages: List<SupportMessageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSupportMessage(message: SupportMessageEntity)

    @Query("DELETE FROM support_messages")
    suspend fun clearAllSupportMessages()
}

@Database(
    entities = [UserEntity::class, InboxEntity::class, MessageEntity::class, SupportMessageEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun inboxDao(): InboxDao
    abstract fun messageDao(): MessageDao
    abstract fun supportMessageDao(): SupportMessageDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "temp_mail_database"
                )
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
