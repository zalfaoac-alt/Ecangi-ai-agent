package org.ecangi.agent

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "task_states")
data class TaskStateEntity(
    @PrimaryKey val taskId: String,
    val conversationId: String,
    val request: String,
    val provider: String,
    val status: String,
    val currentStep: Int,
    val outputs: String,
    val updatedAt: Long
)

@Dao
interface TaskStateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(task: TaskStateEntity)

    @Query("SELECT * FROM task_states WHERE taskId = :id LIMIT 1")
    fun get(id: String): TaskStateEntity?

    @Query("SELECT * FROM task_states WHERE status IN ('QUEUED','RUNNING') ORDER BY updatedAt ASC")
    fun pending(): List<TaskStateEntity>

    @Query("SELECT * FROM task_states ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<TaskStateEntity>>
}

/** Dedicated DB preserves the existing Room memory schema and JSON task history. */
@Database(entities = [TaskStateEntity::class], version = 1, exportSchema = false)
abstract class AgentTaskDatabase : RoomDatabase() {
    abstract fun tasks(): TaskStateDao
    companion object {
        @Volatile private var instance: AgentTaskDatabase? = null
        fun get(context: Context): AgentTaskDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext,
                    AgentTaskDatabase::class.java, "ignacio-task-state-v2.db")
                    .build().also { instance = it }
            }
    }
}
