package org.ecangi.agent.execution

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Canonical task ledger lives beside chat and durable memory in SovereignDatabase. */
@Entity(tableName = "unified_tasks", indices = [Index(value = ["updatedAt"])])
data class UnifiedTaskEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val prompt: String,
    val route: String,
    val state: String,
    val result: String,
    val createdAt: Long,
    val updatedAt: Long,
    val error: String
)

@Entity(tableName = "unified_approvals")
data class UnifiedApprovalEntity(
    @PrimaryKey val taskId: String,
    val callId: String,
    val tool: String,
    val arguments: String,
    val description: String,
    val state: String,
    val createdAt: Long,
    val result: String
)

@Dao
interface UnifiedTaskDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: UnifiedTaskEntity)

    @Query("SELECT * FROM unified_tasks WHERE id = :id LIMIT 1")
    suspend fun get(id: String): UnifiedTaskEntity?

    @Query("UPDATE unified_tasks SET state = :state, result = :result, error = :error, updatedAt = :at WHERE id = :id")
    suspend fun transition(id: String, state: String, result: String, error: String, at: Long): Int

    @Query("SELECT * FROM unified_tasks WHERE id = :id LIMIT 1")
    fun observe(id: String): Flow<UnifiedTaskEntity?>

    @Query("SELECT * FROM unified_tasks ORDER BY updatedAt DESC LIMIT 1")
    fun latest(): Flow<UnifiedTaskEntity?>

    @Query("SELECT * FROM unified_tasks WHERE state IN ('REPORTED', 'VERIFIED_LOCAL', 'EXECUTED_UNVERIFIED', 'PARTIALLY_EXECUTED') ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recentFinished(limit: Int): List<UnifiedTaskEntity>

    @Query("SELECT * FROM unified_tasks WHERE chatId = :chatId ORDER BY createdAt DESC LIMIT 50")
    fun forChat(chatId: String): Flow<List<UnifiedTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun propose(approval: UnifiedApprovalEntity): Long

    @Query("SELECT * FROM unified_approvals WHERE taskId = :id LIMIT 1")
    suspend fun approval(id: String): UnifiedApprovalEntity?

    @Query("SELECT * FROM unified_approvals WHERE state = 'WAITING' ORDER BY createdAt ASC LIMIT 1")
    fun pending(): Flow<UnifiedApprovalEntity?>

    @Query("UPDATE unified_approvals SET state = 'CLAIMED' WHERE taskId = :id AND state = 'WAITING'")
    suspend fun claim(id: String): Int

    @Query("UPDATE unified_approvals SET state = :state, result = :result WHERE taskId = :id AND state = 'CLAIMED'")
    suspend fun resolve(id: String, state: String, result: String): Int
}
