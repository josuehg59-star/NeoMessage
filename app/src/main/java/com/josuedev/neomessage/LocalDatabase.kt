package com.josuedev.neomessage

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
    val text: String,
    val timestamp: Long,
    val senderId: String,
    val senderName: String,
    val chatId: String,
    val isDeletedForEveryone: Boolean = false,
    val expiryTime: Long? = null,
    val isStarred: Boolean = false,
    val replyToText: String? = null,
    val replyToSender: String? = null,
    val isRead: Boolean = false,
    val isDelivered: Boolean = false,
    val isEdited: Boolean = false,
    val reactionsRaw: String = ""
)

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp ASC")
    fun getMessagesForChat(chatId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    suspend fun getAllMessagesDirect(): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY timestamp ASC")
    fun observeAllMessages(): Flow<List<MessageEntity>>

    @Query("UPDATE messages SET isRead = 1, isDelivered = 1 WHERE id = :id")
    suspend fun markMessageAsReadById(id: String)

    @Query("SELECT DISTINCT chatId FROM messages")
    suspend fun getDistinctChatIds(): List<String>

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestMessage(chatId: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun clearChat(chatId: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessageById(id: String)

    @Query("DELETE FROM messages WHERE expiryTime IS NOT NULL AND expiryTime < :now")
    suspend fun deleteExpiredMessages(now: Long)
}

@Database(entities = [MessageEntity::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messageDao(): MessageDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                try { db.execSQL("ALTER TABLE messages ADD COLUMN isRead INTEGER NOT NULL DEFAULT 0") } catch (_: Exception) {}
                try { db.execSQL("ALTER TABLE messages ADD COLUMN isDelivered INTEGER NOT NULL DEFAULT 0") } catch (_: Exception) {}
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                try { db.execSQL("ALTER TABLE messages ADD COLUMN isEdited INTEGER NOT NULL DEFAULT 0") } catch (_: Exception) {}
                try { db.execSQL("ALTER TABLE messages ADD COLUMN reactionsRaw TEXT NOT NULL DEFAULT ''") } catch (_: Exception) {}
            }
        }

        private val MIGRATION_1_3 = object : androidx.room.migration.Migration(1, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                MIGRATION_1_2.migrate(db)
                MIGRATION_2_3.migrate(db)
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "neo_message_db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_1_3)
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

// Extensiones para convertir entre CloudMessage y MessageEntity
fun CloudMessage.toEntity(chatId: String): MessageEntity = MessageEntity(
    id = id,
    text = text,
    timestamp = timestamp,
    senderId = senderId,
    senderName = senderName,
    chatId = chatId,
    isDeletedForEveryone = isDeletedForEveryone,
    expiryTime = expiryTime,
    isStarred = isStarred,
    replyToText = replyToText,
    replyToSender = replyToSender,
    isRead = readBy.isNotEmpty(),
    isDelivered = deliveredTo.isNotEmpty(),
    isEdited = isEdited,
    reactionsRaw = reactions.entries.joinToString("|") { "${it.key}:${it.value}" }
)

fun MessageEntity.toCloud(): CloudMessage {
    val parsedReactions = if (reactionsRaw.isNotBlank()) {
        reactionsRaw.split("|").mapNotNull {
            val parts = it.split(":", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else null
        }.toMap()
    } else emptyMap()

    return CloudMessage(
        id = id,
        text = text,
        timestamp = timestamp,
        senderId = senderId,
        senderName = senderName,
        isDeletedForEveryone = isDeletedForEveryone,
        expiryTime = expiryTime,
        isStarred = isStarred,
        replyToText = replyToText,
        replyToSender = replyToSender,
        isEdited = isEdited,
        reactions = parsedReactions,
        readBy = if (isRead) mapOf("read" to true) else emptyMap(),
        deliveredTo = if (isDelivered) mapOf("delivered" to true) else emptyMap()
    )
}
