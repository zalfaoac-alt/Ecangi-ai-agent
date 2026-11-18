package org.ecangi.agent

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import org.ecangi.agent.security.IgnacioEncryptedRoom
import org.ecangi.agent.cognitive.SemanticMemoryVector
import org.ecangi.agent.execution.UnifiedTaskDao
import org.ecangi.agent.execution.UnifiedTaskEntity
import org.ecangi.agent.execution.UnifiedApprovalEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

@Entity(tableName = "memories", indices = [Index(value = ["sourceId"])])
data class MemoryEntity(@PrimaryKey val id: String, val kind: String, val content: String,
                        val sourceId: String?, val createdAt: Long)
@Entity(tableName = "ReflectionMemory")
data class ReflectionMemory(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "task_goal") val taskGoal: String,
    @ColumnInfo(name = "failed_step") val failedStep: String,
    @ColumnInfo(name = "error_message") val errorMessage: String,
    val solution: String
)
@Entity(tableName = "task_states")
data class TaskStateEntity(@PrimaryKey val id: String, val request: String, val state: String,
                           val createdAt: String, val updatedAt: String, val error: String?, @ColumnInfo(defaultValue = "''") val chatId: String = "")
@Entity(tableName = "approval_plans")
data class ApprovalPlanEntity(@PrimaryKey val taskId: String, val planJson: String, val status: String, val createdAt: Long)
@Entity(tableName = "task_events", primaryKeys = ["taskId", "ordinal"])
data class TaskEventEntity(val taskId: String, val ordinal: Int, val type: String,
                           val at: String, val detail: String)
@Entity(tableName = "conversations")
data class ConversationEntity(@PrimaryKey val id: String, val title: String, val updatedAt: Long)
@Entity(tableName = "chat_lines", primaryKeys = ["conversationId", "ordinal"])
data class ChatLineEntity(val conversationId: String, val ordinal: Int, val role: String, val content: String)
@Entity(tableName = "executed_actions")
data class ExecutedActionEntity(@PrimaryKey val fingerprint: String, val taskId: String, val tool: String, val status: String, val createdAt: Long)
@Entity(tableName = "notes")
data class NoteEntity(@PrimaryKey val id: String, val createdAt: String, val text: String)
@Entity(tableName = "migration_markers")
data class MigrationMarkerEntity(@PrimaryKey val source: String, val sha256: String)


@Entity(tableName = "task_summaries", indices = [Index(value = ["updatedAt"])])
data class TaskSummaryEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val goal: String,
    val summary: String,
    val status: String,
    val updatedAt: Long
)

/** Stages prior to TOOL_HANDOFF are inference-only and safe to resume. */
@Entity(tableName = "swarm_checkpoints")
data class SwarmCheckpointEntity(
    @PrimaryKey val taskId: String,
    val goal: String,
    val research: String,
    val analysis: String,
    val draft: String,
    val feedback: String,
    val revisionCount: Int,
    val stage: String,
    val updatedAt: Long
)

@Dao interface SovereignDao {
    @Upsert suspend fun upsertTaskSummary(entity: TaskSummaryEntity)
    @Query("SELECT * FROM task_summaries ORDER BY updatedAt DESC")
    suspend fun allTaskSummaries(): List<TaskSummaryEntity>
    @Query("SELECT * FROM chat_lines ORDER BY rowid DESC")
    suspend fun allChatLines(): List<ChatLineEntity>
    // SQL-side filtering prevents loading the complete archive into Android heap.
    @Query("SELECT * FROM task_summaries WHERE status IN ('COMPLETED', 'CONVERSATION') AND (goal LIKE '%' || :term || '%' OR summary LIKE '%' || :term || '%') ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun searchTaskSummaries(term: String, limit: Int): List<TaskSummaryEntity>
    @Query("SELECT * FROM chat_lines WHERE content LIKE '%' || :term || '%' ORDER BY rowid DESC LIMIT :limit")
    suspend fun searchChatLines(term: String, limit: Int): List<ChatLineEntity>
    @Query("SELECT EXISTS(SELECT 1 FROM task_summaries WHERE id = :id)")
    suspend fun hasTaskSummary(id: String): Boolean
    @Query("SELECT * FROM task_summaries ORDER BY updatedAt DESC LIMIT 100")
    suspend fun recentTaskSummaries(): List<TaskSummaryEntity>
    @Query("SELECT * FROM chat_lines ORDER BY rowid DESC LIMIT 90")
    suspend fun recentChatLines(): List<ChatLineEntity>

    @Query("SELECT substr(content, 1, 500) FROM chat_lines WHERE role = 'user' ORDER BY rowid DESC LIMIT 24")
    suspend fun recentUserExcerpts(): List<String>

    @Query("SELECT substr(goal, 1, 500) || ': ' || substr(summary, 1, 900) FROM task_summaries WHERE status IN ('COMPLETED', 'CONVERSATION') ORDER BY updatedAt DESC LIMIT 8")
    suspend fun recentProjectExcerpts(): List<String>
    @Upsert suspend fun upsertSwarmCheckpoint(entity: SwarmCheckpointEntity)
    @Query("SELECT * FROM swarm_checkpoints WHERE taskId = :taskId")
    suspend fun swarmCheckpoint(taskId: String): SwarmCheckpointEntity?
    @Query("SELECT * FROM task_states WHERE state = 'QUEUED' ORDER BY createdAt LIMIT 30")
    suspend fun queuedTasks(): List<TaskStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveReflection(item: ReflectionMemory)
    @Query("SELECT * FROM ReflectionMemory WHERE task_goal LIKE '%' || :query || '%' OR failed_step LIKE '%' || :query || '%' ORDER BY rowid DESC LIMIT 5")
    suspend fun similarReflections(query: String): List<ReflectionMemory>
    @Query("SELECT * FROM ReflectionMemory ORDER BY rowid DESC LIMIT 5")
    suspend fun recentReflections(): List<ReflectionMemory>

    @Query("SELECT * FROM approval_plans WHERE taskId = :id") fun approvalPlanFlow(id: String): Flow<ApprovalPlanEntity?>
    @Query("SELECT * FROM approval_plans WHERE status = 'WAITING_FOR_APPROVAL' ORDER BY createdAt DESC LIMIT 1") fun pendingApprovalFlow(): Flow<ApprovalPlanEntity?>
    @Query("UPDATE approval_plans SET status = :newStatus WHERE taskId = :id AND status = :oldStatus") suspend fun transitionApproval(id: String, oldStatus: String, newStatus: String): Int
    @Query("SELECT * FROM approval_plans WHERE status = 'APPROVED'") suspend fun approvedPlans(): List<ApprovalPlanEntity>
    @Query("SELECT * FROM approval_plans WHERE status = 'WAITING_FOR_APPROVAL' ORDER BY createdAt DESC LIMIT 1") suspend fun pendingApprovalPlan(): ApprovalPlanEntity?
    @Query("SELECT * FROM approval_plans WHERE taskId = :taskId") suspend fun approvalPlan(taskId: String): ApprovalPlanEntity?
    @Upsert suspend fun upsertApprovalPlan(plan: ApprovalPlanEntity)
    @Query("SELECT * FROM memories ORDER BY createdAt") suspend fun allMemories(): List<MemoryEntity>
    @Query("SELECT * FROM memories WHERE kind = 'fact' ORDER BY createdAt DESC LIMIT 20") suspend fun recentFacts(): List<MemoryEntity>
    @Query("SELECT * FROM memories WHERE kind = 'approved_fact' ORDER BY createdAt DESC LIMIT :limit") suspend fun recentApprovedFacts(limit: Int): List<MemoryEntity>
    @Query("SELECT * FROM task_events ORDER BY taskId, ordinal") suspend fun allTaskEvents(): List<TaskEventEntity>
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC") fun allConversations(): Flow<List<ConversationEntity>>
    @Query("SELECT * FROM conversations WHERE id = :id") suspend fun conversation(id: String): ConversationEntity?
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertConversation(item: ConversationEntity)
    @Update suspend fun updateConversation(item: ConversationEntity)
    @Query("SELECT * FROM chat_lines WHERE conversationId = :id ORDER BY ordinal") fun chatLines(id: String): Flow<List<ChatLineEntity>>
    @Query("SELECT COUNT(*) FROM chat_lines WHERE conversationId = :id") suspend fun chatCount(id: String): Int
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertChatLine(item: ChatLineEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun reserveAction(action: ExecutedActionEntity): Long
    @Query("SELECT * FROM executed_actions WHERE fingerprint = :fingerprint") suspend fun executedAction(fingerprint: String): ExecutedActionEntity?
    @Query("SELECT * FROM notes ORDER BY createdAt") suspend fun allNotes(): List<NoteEntity>
    @Query("SELECT COUNT(*) FROM notes") suspend fun noteCount(): Int
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertNote(item: NoteEntity)

    @Upsert suspend fun upsertMemory(entity: MemoryEntity)
    @Upsert suspend fun upsertSemanticVector(entity: SemanticMemoryVector)
    @Query("SELECT * FROM semantic_memory_vectors ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recentSemanticVectors(limit: Int): List<SemanticMemoryVector>
    @Query("SELECT * FROM semantic_memory_vectors WHERE key = :key LIMIT 1")
    suspend fun semanticVector(key: String): SemanticMemoryVector?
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
    @Query("SELECT * FROM task_states WHERE chatId = '' ORDER BY createdAt") suspend fun tasksWithoutChat(): List<TaskStateEntity>
    @Query("SELECT * FROM task_states ORDER BY createdAt") fun allTasks(): Flow<List<TaskStateEntity>>
}
@Database(entities = [MemoryEntity::class, TaskStateEntity::class, TaskEventEntity::class,
    MigrationMarkerEntity::class, ConversationEntity::class, ChatLineEntity::class, NoteEntity::class, ExecutedActionEntity::class, ApprovalPlanEntity::class, ReflectionMemory::class, TaskSummaryEntity::class, SwarmCheckpointEntity::class, UnifiedTaskEntity::class, UnifiedApprovalEntity::class, SemanticMemoryVector::class], version = 9, exportSchema = false)
abstract class SovereignDatabase : RoomDatabase() {
    abstract fun dao(): SovereignDao
    abstract fun unifiedTasks(): UnifiedTaskDao
    companion object {
        suspend fun getContextTransaction(dao: SovereignDao, block: suspend () -> Unit) {
            instance?.withTransaction { block() } ?: error("Room not initialized")
        }
        @Volatile private var instance: SovereignDatabase? = null
        fun get(context: Context): SovereignDatabase =
            instance ?: synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    val testing = IgnacioEncryptedRoom.isRobolectric()
                    if (!testing) {
                        // No automatic plaintext-to-ciphertext conversion. Fail closed,
                        // so a user with real legacy data must explicitly migrate or back up.
                        check(!app.getDatabasePath("ignacio-sovereign-v1.db").exists()) {
                            "PLAINTEXT_DATABASE_REQUIRES_EXPLICIT_MIGRATION_OR_CLEAN_INSTALL"
                        }
                    }
                    val builder = Room.databaseBuilder(app, SovereignDatabase::class.java,
                        if (testing) "ignacio-sovereign-v1.db" else "ignacio-sovereign-encrypted-v1.db")
                    builder.addMigrations(object : androidx.room.migration.Migration(1, 2) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS conversations (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                            db.execSQL("CREATE TABLE IF NOT EXISTS chat_lines (conversationId TEXT NOT NULL, ordinal INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, PRIMARY KEY(conversationId, ordinal))")
                            db.execSQL("CREATE TABLE IF NOT EXISTS notes (id TEXT NOT NULL PRIMARY KEY, createdAt TEXT NOT NULL, text TEXT NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(2, 3) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS executed_actions (fingerprint TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL, tool TEXT NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(3, 4) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE task_states ADD COLUMN chatId TEXT NOT NULL DEFAULT ''")
                        }
                    }, object : androidx.room.migration.Migration(4, 5) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS approval_plans (taskId TEXT NOT NULL PRIMARY KEY, planJson TEXT NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(5, 6) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS ReflectionMemory (id TEXT NOT NULL PRIMARY KEY, task_goal TEXT NOT NULL, failed_step TEXT NOT NULL, error_message TEXT NOT NULL, solution TEXT NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(6, 7) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS task_summaries (id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, goal TEXT NOT NULL, summary TEXT NOT NULL, status TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS index_task_summaries_updatedAt ON task_summaries (updatedAt)")
                            db.execSQL("CREATE TABLE IF NOT EXISTS swarm_checkpoints (taskId TEXT NOT NULL PRIMARY KEY, goal TEXT NOT NULL, research TEXT NOT NULL, analysis TEXT NOT NULL, draft TEXT NOT NULL, feedback TEXT NOT NULL, revisionCount INTEGER NOT NULL, stage TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(7, 8) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS unified_tasks (id TEXT NOT NULL PRIMARY KEY, chatId TEXT NOT NULL, prompt TEXT NOT NULL, route TEXT NOT NULL, state TEXT NOT NULL, result TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, error TEXT NOT NULL)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS index_unified_tasks_updatedAt ON unified_tasks (updatedAt)")
                            db.execSQL("CREATE TABLE IF NOT EXISTS unified_approvals (taskId TEXT NOT NULL PRIMARY KEY, callId TEXT NOT NULL, tool TEXT NOT NULL, arguments TEXT NOT NULL, description TEXT NOT NULL, state TEXT NOT NULL, createdAt INTEGER NOT NULL, result TEXT NOT NULL)")
                        }
                    }, object : androidx.room.migration.Migration(8, 9) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("CREATE TABLE IF NOT EXISTS semantic_memory_vectors (key TEXT NOT NULL PRIMARY KEY, model TEXT NOT NULL, dimensions INTEGER NOT NULL, vector BLOB NOT NULL, textSha256 TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                        }
                    })
                    if (!testing) builder.openHelperFactory(IgnacioEncryptedRoom.factory(app, "sovereign"))
                    builder.build().also { instance = it }
                }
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
        if (!tasksFile.exists()) {
            check(!eventsFile.exists() || eventsFile.length() == 0L) { "Orphaned legacy events" }
            return@withContext 0
        }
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
        require(eventRows.all { row -> taskRows.any { it.id == row.taskId } }) { "Orphan event" }
        db.withTransaction {
            check(db.dao().totalTasks() == 0 || db.dao().marker(source) != null) { "Room already contains tasks without migration marker" }
            db.dao().upsertTasks(taskRows)
            db.dao().upsertEvents(eventRows)
            check(taskRows.isEmpty() || db.dao().countTasks(taskRows.map { it.id }) == taskRows.size)
            for ((id, count) in ordinals) check(db.dao().eventCount(id) == count)
            db.dao().mark(MigrationMarkerEntity(source, hash))
        }
        // Never delete the original JSON files.
        taskRows.size
    }
}
