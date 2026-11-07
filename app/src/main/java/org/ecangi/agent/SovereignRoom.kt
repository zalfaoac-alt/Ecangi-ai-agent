package org.ecangi.agent

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

@Entity(tableName = "memories", indices = [Index(value = ["sourceId"])])
data class MemoryEntity(@PrimaryKey val id: String, val kind: String, val content: String,
                        val sourceId: String?, val createdAt: Long)
@Entity(tableName = "task_states")
data class TaskStateEntity(@PrimaryKey val id: String, val request: String, val state: String,
                           val createdAt: String, val updatedAt: String, val error: String?)
@Entity(tableName = "task_events", primaryKeys = ["taskId", "ordinal"])
data class TaskEventEntity(val taskId: String, val ordinal: Int, val type: String,
                           val at: String, val detail: String)
@Entity(tableName = "migration_markers")
data class MigrationMarkerEntity(@PrimaryKey val source: String, val sha256: String)

@Dao interface SovereignDao {
    @Upsert suspend fun upsertMemory(entity: MemoryEntity)
    @Query("SELECT * FROM memories WHERE id = :id") suspend fun memory(id: String): MemoryEntity?
    @Query("SELECT * FROM memories WHERE content LIKE '%' || :query || '%' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun search(query: String, limit: Int): List<MemoryEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertTasks(tasks: List<TaskStateEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertEvents(events: List<TaskEventEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun mark(marker: MigrationMarkerEntity)
    @Query("SELECT * FROM migration_markers WHERE source = :source") suspend fun marker(source: String): MigrationMarkerEntity?
    @Query("SELECT COUNT(*) FROM task_states WHERE id IN (:ids)") suspend fun countTasks(ids: List<String>): Int
    @Query("SELECT COUNT(*) FROM task_events WHERE taskId = :id") suspend fun eventCount(id: String): Int
    @Query("SELECT * FROM task_states WHERE id = :id") suspend fun task(id: String): TaskStateEntity?
    @Query("SELECT COUNT(*) FROM task_states") suspend fun totalTasks(): Int
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTask(task: TaskStateEntity)
    @Update suspend fun updateTask(task: TaskStateEntity)
    @Query("SELECT * FROM task_states WHERE state = 'RUNNING'") suspend fun runningTasks(): List<TaskStateEntity>
    @Query("SELECT * FROM task_events WHERE taskId = :id ORDER BY ordinal") suspend fun eventsFor(id: String): List<TaskEventEntity>
    @Query("SELECT COALESCE(MAX(ordinal), 0) FROM task_events WHERE taskId = :id") suspend fun maxOrdinal(id: String): Int
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertEvent(event: TaskEventEntity)
    suspend fun appendEvent(id: String, type: String, detail: String) {
        insertEvent(TaskEventEntity(id, maxOrdinal(id) + 1, type, java.time.Instant.now().toString(), detail))
    }
    @Query("SELECT * FROM task_states ORDER BY createdAt") suspend fun allTasks(): List<TaskStateEntity>
}
@Database(entities = [MemoryEntity::class, TaskStateEntity::class, TaskEventEntity::class,
    MigrationMarkerEntity::class], version = 1, exportSchema = false)
abstract class SovereignDatabase : RoomDatabase() {
    abstract fun dao(): SovereignDao
    companion object {\n        suspend fun getContextTransaction(dao: SovereignDao, block: suspend () -> Unit) {\n            instance?.withTransaction { block() } ?: error("Room not initialized")\n        }
        @Volatile private var instance: SovereignDatabase? = null
        fun get(context: Context): SovereignDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, SovereignDatabase::class.java,
                    "ignacio-sovereign-v1.db").build().also { instance = it }
            }
    }
}
class RoomMemoryRepository(private val dao: SovereignDao) : MemoryRepository {
    override suspend fun upsert(record: MemoryRecord) =
        dao.upsertMemory(MemoryEntity(record.id, record.kind, record.content, record.sourceId, record.createdAt))
    override suspend fun find(id: String): MemoryRecord? = dao.memory(id)?.let {
        MemoryRecord(it.id, it.kind, it.content, it.sourceId, it.createdAt)
    }
    override suspend fun search(query: String, limit: Int): List<MemoryRecord> {
        require(limit in 1..100 && query.length <= 256)
        return dao.search(query, limit).map { MemoryRecord(it.id, it.kind, it.content, it.sourceId, it.createdAt) }
    }
}
/** Non-destructive, transactional import; JSON is retained for recovery. */
class JsonToRoomImporter(private val context: Context, private val db: SovereignDatabase) {
    suspend fun importExisting(): Int = withContext(Dispatchers.IO) {
        val tasksFile = File(context.filesDir, "ignacio-tasks-v1.json")
        val eventsFile = File(context.filesDir, "ignacio-task-events-v1.json")
        if (!tasksFile.exists()) {\n            check(!eventsFile.exists() || eventsFile.length() == 0L) { "Orphaned legacy events" }\n            return@withContext 0\n        }
        val tasksBytes = tasksFile.readBytes()
        val eventsBytes = if (eventsFile.exists()) eventsFile.readBytes() else ByteArray(0)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(tasksBytes); digest.update(0); digest.update(eventsBytes)
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val source = "tasks-json-v1"
        if (db.dao().marker(source)?.sha256 == hash) return@withContext 0
        val array = JSONArray(String(tasksBytes, Charsets.UTF_8))
        val events = if (eventsBytes.isNotEmpty()) JSONArray(String(eventsBytes, Charsets.UTF_8)) else JSONArray()
        val taskRows = (0 until array.length()).map { i ->
            val j = array.getJSONObject(i)
            TaskStateEntity(j.getString("id"), j.getString("request"), j.getString("state"),
                j.getString("createdAt"), j.getString("updatedAt"), j.optString("error").takeUnless { it == "null" || it.isEmpty() })
        }
        require(taskRows.map { it.id }.toSet().size == taskRows.size) { "Duplicate task IDs" }
        val ordinals = mutableMapOf<String, Int>()
        val eventRows = (0 until events.length()).map { i ->
            val j = events.getJSONObject(i)
            val id = j.getString("taskId")
            val next = (ordinals[id] ?: 0) + 1
            ordinals[id] = next
            TaskEventEntity(id, next, j.getString("type"), j.getString("at"), j.getString("detail"))
        }
        require(eventRows.all { row -> taskRows.any { it.id == row.taskId } }) { "Orphan event" }\n        db.withTransaction {
            check(db.dao().totalTasks() == 0 || db.dao().marker(source) != null) { "Room already contains tasks without migration marker" }\n            db.dao().upsertTasks(taskRows)
            db.dao().upsertEvents(eventRows)
            check(taskRows.isEmpty() || db.dao().countTasks(taskRows.map { it.id }) == taskRows.size)
            for ((id, count) in ordinals) check(db.dao().eventCount(id) == count)
            db.dao().mark(MigrationMarkerEntity(source, hash))
        }
        // Never delete the original JSON files.
        taskRows.size
    }
}
