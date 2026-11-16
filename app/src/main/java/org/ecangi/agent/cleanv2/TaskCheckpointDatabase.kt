package org.ecangi.agent.cleanv2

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
import kotlinx.coroutines.flow.Flow

/** Separate checkpoint database: does not alter SovereignDatabase or its migrations. */
@Entity(tableName = "autonomous_task_checkpoints")
data class TaskCheckpoint(
    @PrimaryKey val id: String,
    val prompt: String,
    val state: String,
    val result: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface TaskCheckpointDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: TaskCheckpoint)
    @Query("SELECT * FROM autonomous_task_checkpoints WHERE id = :id LIMIT 1")
    suspend fun get(id: String): TaskCheckpoint?
    @Query("SELECT * FROM autonomous_task_checkpoints ORDER BY updatedAt DESC LIMIT 1")
    fun latest(): Flow<TaskCheckpoint?>
}

@Database(entities = [TaskCheckpoint::class], version = 1, exportSchema = false)
abstract class TaskCheckpointDatabase : RoomDatabase() {
    abstract fun checkpoints(): TaskCheckpointDao
    companion object {
        @Volatile private var instance: TaskCheckpointDatabase? = null
        fun get(context: Context): TaskCheckpointDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext,
                    TaskCheckpointDatabase::class.java, "clean_v2_task_checkpoints.db")
                    .build().also { instance = it }
            }
    }
}
