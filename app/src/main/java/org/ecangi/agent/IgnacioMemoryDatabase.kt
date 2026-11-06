package org.ecangi.agent

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/** Durable mirror of existing JSON conversations; never deletes or rewrites the legacy files. */
@Entity(tableName = "memory_messages", indices = [
    Index(value = ["conversationId", "position"], unique = true),
    Index(value = ["conversationId", "createdAt"])
])
data class MemoryMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val position: Int,
    val role: String,
    val content: String,
    val createdAt: Long
)

@Entity(tableName = "memory_research", indices = [Index(value = ["conversationId", "createdAt"])])
data class ResearchResultEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val query: String,
    val resultsJson: String,
    val createdAt: Long
)

@Dao
interface MemoryMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAll(messages: List<MemoryMessageEntity>): List<Long>

    @Query("SELECT * FROM memory_messages WHERE conversationId = :conversationId ORDER BY position ASC")
    fun all(conversationId: String): List<MemoryMessageEntity>

    @Query("SELECT COUNT(*) FROM memory_messages WHERE conversationId = :conversationId")
    fun count(conversationId: String): Int
}

@Dao
interface ResearchResultDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(result: ResearchResultEntity)

    @Query("SELECT * FROM memory_research WHERE conversationId = :conversationId ORDER BY createdAt DESC LIMIT :limit")
    fun recent(conversationId: String, limit: Int): List<ResearchResultEntity>
}

@Database(entities = [MemoryMessageEntity::class, ResearchResultEntity::class], version = 1, exportSchema = false)
abstract class IgnacioMemoryDatabase : RoomDatabase() {
    abstract fun messages(): MemoryMessageDao
    abstract fun research(): ResearchResultDao

    companion object {
        @Volatile private var instance: IgnacioMemoryDatabase? = null
        fun get(context: Context): IgnacioMemoryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext,
                    IgnacioMemoryDatabase::class.java, "ignacio-memory-v1.db")
                    .build().also { instance = it }
            }
    }
}
