package com.familychat.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "members")
data class MemberEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val roleLabel: String,
    val pinHash: String,
    val salt: String,
    val createdAt: Long,
    val isAdmin: Boolean = false,
    val tokenVersion: Int = 1,
    val phone: String = ""
)

@Entity(tableName = "authorized_phones")
data class AuthorizedPhoneEntity(
    @PrimaryKey val phone: String,
    val note: String = "",
    val passcode: String = "",
    val passcodeHash: String = "",
    val passcodeSalt: String = "",
    val syncedToManager: Boolean = false,
    val createdAt: Long,
    val usedByMemberId: String? = null,
    val usedByDisplayName: String? = null
)

@Entity(tableName = "rooms")
data class RoomEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val createdAt: Long,
    val isPublic: Boolean = false,
    val visibleToAll: Boolean = true,
    val visibleMemberIdsCsv: String = "",
    val channelKey: String = "",
    val aiEnabled: Boolean = false,
    val autoCleanDays: Int = 0,
    val isPrivate: Boolean = false
)

data class RoomMessageCount(
    val roomId: String,
    val messageCount: Int
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val senderRole: String,
    val ciphertext: String,
    val iv: String,
    val createdAt: Long
)

@Entity(tableName = "client_messages")
data class ClientLocalMessageEntity(
    @PrimaryKey val localKey: String,
    val ownerAccountKey: String,
    val messageId: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val senderRole: String,
    val ciphertext: String,
    val iv: String,
    val createdAt: Long
)

@Entity(tableName = "wipe_tombstones")
data class WipeTombstoneEntity(
    @PrimaryKey val id: String,
    val roomId: String,
    val senderId: String = "",
    val wipeAllSenders: Boolean = false,
    val cutoffTimestamp: Long,
    val createdAt: Long
)

@Entity(tableName = "server_config")
data class ServerConfigEntity(
    @PrimaryKey val key: String,
    val value: String
)

@Entity(tableName = "extracted_forms")
data class ExtractedFormEntity(
    @PrimaryKey val id: String,
    val formType: String,
    val title: String,
    val rowsJson: String,
    val csvContent: String,
    val sourceSnippet: String,
    val modelUsed: String,
    val createdAt: Long
)

@Entity(tableName = "ai_creative_assets")
data class AiCreativeAssetEntity(
    @PrimaryKey val id: String,
    val assetType: String, // "image" | "music"
    val title: String,
    val prompt: String,
    val filePath: String,
    val modelUsed: String,
    val durationSec: Int = 0,
    val createdAt: Long
)

@Dao
interface MemberDao {
    @Query("SELECT * FROM members ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<MemberEntity>>

    @Query("SELECT * FROM members ORDER BY createdAt ASC")
    suspend fun getAll(): List<MemberEntity>

    @Query("SELECT * FROM members WHERE LOWER(displayName) = LOWER(:displayName) LIMIT 1")
    suspend fun findByName(displayName: String): MemberEntity?

    @Query("SELECT * FROM members WHERE LOWER(phone) = LOWER(:phone) AND phone != '' LIMIT 1")
    suspend fun findByPhone(phone: String): MemberEntity?

    @Query("SELECT * FROM members WHERE (LOWER(phone) = LOWER(:account) AND phone != '') OR LOWER(displayName) = LOWER(:account) LIMIT 1")
    suspend fun findByPhoneOrName(account: String): MemberEntity?

    @Query("SELECT * FROM members WHERE isAdmin = 1 ORDER BY createdAt ASC LIMIT 1")
    suspend fun findAdmin(): MemberEntity?

    @Query("SELECT * FROM members WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): MemberEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(member: MemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(member: MemberEntity)

    @Query("UPDATE members SET isAdmin = CASE WHEN (LOWER(phone) = LOWER(:account) AND phone != '') OR LOWER(displayName) = LOWER(:account) THEN 1 ELSE 0 END")
    suspend fun setOnlyAdminByAccount(account: String)

    @Query("UPDATE members SET phone = :phone, displayName = :displayName, roleLabel = :roleLabel, pinHash = :pinHash, salt = :salt, isAdmin = 1, tokenVersion = tokenVersion + 1 WHERE id = :id")
    suspend fun updateAdminAccount(
        id: String,
        phone: String,
        displayName: String,
        roleLabel: String,
        pinHash: String,
        salt: String
    )

    @Query("UPDATE members SET pinHash = :pinHash, salt = :salt, tokenVersion = tokenVersion + 1 WHERE id = :id")
    suspend fun updatePinAndBumpVersion(id: String, pinHash: String, salt: String)

    @Query("UPDATE members SET displayName = :displayName WHERE id = :id")
    suspend fun updateDisplayName(id: String, displayName: String)

    @Query("UPDATE members SET tokenVersion = tokenVersion + 1 WHERE id = :id")
    suspend fun bumpTokenVersion(id: String)

    @Query("DELETE FROM members WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM members")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM members")
    suspend fun count(): Int
}

@Dao
interface AuthorizedPhoneDao {
    @Query("SELECT * FROM authorized_phones ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AuthorizedPhoneEntity>>

    @Query("SELECT * FROM authorized_phones ORDER BY createdAt DESC")
    suspend fun getAll(): List<AuthorizedPhoneEntity>

    @Query("SELECT * FROM authorized_phones WHERE LOWER(phone) = LOWER(:phone) LIMIT 1")
    suspend fun findByPhone(phone: String): AuthorizedPhoneEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AuthorizedPhoneEntity)

    @Query("UPDATE authorized_phones SET usedByMemberId = :memberId, usedByDisplayName = :displayName WHERE LOWER(phone) = LOWER(:phone)")
    suspend fun markUsed(phone: String, memberId: String, displayName: String)

    @Query("UPDATE authorized_phones SET syncedToManager = :synced WHERE LOWER(phone) = LOWER(:phone)")
    suspend fun markSynced(phone: String, synced: Boolean)

    @Query("DELETE FROM authorized_phones WHERE LOWER(phone) = LOWER(:phone)")
    suspend fun deleteByPhone(phone: String)

    @Query("DELETE FROM authorized_phones")
    suspend fun deleteAll()
}

@Dao
interface RoomDao {
    @Query("SELECT * FROM rooms ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<RoomEntity>>

    @Query("SELECT * FROM rooms ORDER BY createdAt ASC")
    suspend fun getAll(): List<RoomEntity>

    @Query("SELECT * FROM rooms WHERE id = :roomId LIMIT 1")
    suspend fun findById(roomId: String): RoomEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(room: RoomEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(room: RoomEntity)

    @Query("UPDATE rooms SET visibleToAll = :visibleToAll, visibleMemberIdsCsv = :visibleMemberIdsCsv WHERE id = :roomId")
    suspend fun updateVisibility(roomId: String, visibleToAll: Boolean, visibleMemberIdsCsv: String)

    @Query("UPDATE rooms SET visibleToAll = :visibleToAll, visibleMemberIdsCsv = :visibleMemberIdsCsv, aiEnabled = :aiEnabled WHERE id = :roomId")
    suspend fun updateConfig(roomId: String, visibleToAll: Boolean, visibleMemberIdsCsv: String, aiEnabled: Boolean)

    @Query("UPDATE rooms SET autoCleanDays = :autoCleanDays WHERE id = :roomId")
    suspend fun updateAutoCleanDays(roomId: String, autoCleanDays: Int)

    @Query("DELETE FROM rooms WHERE id = :roomId")
    suspend fun deleteById(roomId: String)

    @Query("DELETE FROM rooms")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM rooms")
    suspend fun count(): Int
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentByRoom(roomId: String, limit: Int = 150): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND createdAt < :before ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getMessagesBeforeByRoom(roomId: String, before: Long, limit: Int = 150): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE roomId = :roomId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLastByRoom(roomId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id = :messageId LIMIT 1")
    suspend fun findById(messageId: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: MessageEntity)

    @Query("SELECT COUNT(*) FROM messages")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT roomId, COUNT(*) AS messageCount FROM messages GROUP BY roomId")
    fun observeCountsByRoom(): Flow<List<RoomMessageCount>>

    @Query("SELECT * FROM messages WHERE roomId = :roomId")
    suspend fun getAllByRoom(roomId: String): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY createdAt ASC")
    suspend fun getAllMessages(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE roomId = :roomId AND createdAt < :cutoffTimestamp")
    suspend fun getOlderThanByRoom(roomId: String, cutoffTimestamp: Long): List<MessageEntity>

    @Query("DELETE FROM messages WHERE roomId = :roomId")
    suspend fun deleteByRoom(roomId: String): Int

    @Query("DELETE FROM messages WHERE roomId = :roomId AND createdAt < :cutoffTimestamp")
    suspend fun deleteOlderThanByRoom(roomId: String, cutoffTimestamp: Long): Int

    @Query("DELETE FROM messages")
    suspend fun deleteAll(): Int

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int
}

@Dao
interface ConfigDao {
    @Query("SELECT value FROM server_config WHERE `key` = :key LIMIT 1")
    suspend fun getValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setValue(entry: ServerConfigEntity)
}

@Dao
interface ExtractedFormDao {
    @Query("SELECT * FROM extracted_forms ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ExtractedFormEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(form: ExtractedFormEntity)

    @Query("DELETE FROM extracted_forms WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM extracted_forms")
    suspend fun deleteAll()
}

@Dao
interface AiCreativeAssetDao {
    @Query("SELECT * FROM ai_creative_assets ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AiCreativeAssetEntity>>

    @Query("SELECT * FROM ai_creative_assets WHERE assetType = :assetType ORDER BY createdAt DESC")
    suspend fun listByType(assetType: String): List<AiCreativeAssetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(asset: AiCreativeAssetEntity)

    @Query("DELETE FROM ai_creative_assets WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ClientLocalMessageDao {
    @Query("SELECT * FROM client_messages WHERE ownerAccountKey = :ownerAccountKey AND roomId = :roomId ORDER BY createdAt ASC")
    suspend fun getByOwnerAndRoom(ownerAccountKey: String, roomId: String): List<ClientLocalMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ClientLocalMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<ClientLocalMessageEntity>)

    @Query("DELETE FROM client_messages WHERE ownerAccountKey = :ownerAccountKey AND roomId = :roomId AND senderId = :senderId AND createdAt <= :cutoffTimestamp")
    suspend fun deleteSenderBefore(
        ownerAccountKey: String,
        roomId: String,
        senderId: String,
        cutoffTimestamp: Long
    ): Int

    @Query("DELETE FROM client_messages WHERE ownerAccountKey = :ownerAccountKey AND roomId = :roomId AND createdAt <= :cutoffTimestamp")
    suspend fun deleteRoomBefore(
        ownerAccountKey: String,
        roomId: String,
        cutoffTimestamp: Long
    ): Int

    @Query("DELETE FROM client_messages WHERE roomId = :roomId AND senderId = :senderId AND createdAt <= :cutoffTimestamp")
    suspend fun deleteSenderBeforeAllOwners(
        roomId: String,
        senderId: String,
        cutoffTimestamp: Long
    ): Int

    @Query("DELETE FROM client_messages WHERE roomId = :roomId AND createdAt <= :cutoffTimestamp")
    suspend fun deleteRoomBeforeAllOwners(
        roomId: String,
        cutoffTimestamp: Long
    ): Int

    @Query("DELETE FROM client_messages WHERE ownerAccountKey = :ownerAccountKey")
    suspend fun deleteByOwner(ownerAccountKey: String): Int

    @Query("DELETE FROM client_messages WHERE ownerAccountKey = :ownerAccountKey AND createdAt < :cutoffTimestamp")
    suspend fun deleteOlderThanByOwner(ownerAccountKey: String, cutoffTimestamp: Long): Int
}

@Dao
interface WipeTombstoneDao {
    @Query("SELECT * FROM wipe_tombstones ORDER BY createdAt ASC")
    suspend fun getAll(): List<WipeTombstoneEntity>

    @Query("SELECT * FROM wipe_tombstones WHERE roomId = :roomId ORDER BY createdAt ASC")
    suspend fun getByRoom(roomId: String): List<WipeTombstoneEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tombstone: WipeTombstoneEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tombstones: List<WipeTombstoneEntity>)

    @Query("DELETE FROM wipe_tombstones")
    suspend fun deleteAll(): Int
}

@Database(
    entities = [
        MemberEntity::class,
        AuthorizedPhoneEntity::class,
        RoomEntity::class,
        MessageEntity::class,
        ClientLocalMessageEntity::class,
        WipeTombstoneEntity::class,
        ServerConfigEntity::class,
        ExtractedFormEntity::class,
        AiCreativeAssetEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class HearthNodeDatabase : RoomDatabase() {
    abstract fun memberDao(): MemberDao
    abstract fun authorizedPhoneDao(): AuthorizedPhoneDao
    abstract fun roomDao(): RoomDao
    abstract fun messageDao(): MessageDao
    abstract fun clientLocalMessageDao(): ClientLocalMessageDao
    abstract fun wipeTombstoneDao(): WipeTombstoneDao
    abstract fun configDao(): ConfigDao
    abstract fun extractedFormDao(): ExtractedFormDao
    abstract fun aiCreativeAssetDao(): AiCreativeAssetDao

    companion object {
        @Volatile
        private var INSTANCE: HearthNodeDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS extracted_forms (
                        id TEXT NOT NULL PRIMARY KEY,
                        formType TEXT NOT NULL,
                        title TEXT NOT NULL,
                        rowsJson TEXT NOT NULL,
                        csvContent TEXT NOT NULL,
                        sourceSnippet TEXT NOT NULL,
                        modelUsed TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE members ADD COLUMN isAdmin INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE members ADD COLUMN tokenVersion INTEGER NOT NULL DEFAULT 1")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE members ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS authorized_phones (
                        phone TEXT NOT NULL PRIMARY KEY,
                        note TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL,
                        usedByMemberId TEXT,
                        usedByDisplayName TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE authorized_phones ADD COLUMN passcode TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE authorized_phones ADD COLUMN passcodeHash TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE authorized_phones ADD COLUMN passcodeSalt TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE authorized_phones ADD COLUMN syncedToManager INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rooms ADD COLUMN isPublic INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE rooms ADD COLUMN visibleToAll INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE rooms ADD COLUMN visibleMemberIdsCsv TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rooms ADD COLUMN channelKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE rooms ADD COLUMN aiEnabled INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rooms ADD COLUMN autoCleanDays INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ai_creative_assets (
                        id TEXT NOT NULL PRIMARY KEY,
                        assetType TEXT NOT NULL,
                        title TEXT NOT NULL,
                        prompt TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        modelUsed TEXT NOT NULL,
                        durationSec INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rooms ADD COLUMN isPrivate INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE rooms SET isPrivate = 1 WHERE id = 'channel-private'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS client_messages (
                        localKey TEXT NOT NULL PRIMARY KEY,
                        ownerAccountKey TEXT NOT NULL,
                        messageId TEXT NOT NULL,
                        roomId TEXT NOT NULL,
                        senderId TEXT NOT NULL,
                        senderName TEXT NOT NULL,
                        senderRole TEXT NOT NULL,
                        ciphertext TEXT NOT NULL,
                        iv TEXT NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS wipe_tombstones (
                        id TEXT NOT NULL PRIMARY KEY,
                        roomId TEXT NOT NULL,
                        senderId TEXT NOT NULL DEFAULT '',
                        wipeAllSenders INTEGER NOT NULL DEFAULT 0,
                        cutoffTimestamp INTEGER NOT NULL,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): HearthNodeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    HearthNodeDatabase::class.java,
                    "hearth_node.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
