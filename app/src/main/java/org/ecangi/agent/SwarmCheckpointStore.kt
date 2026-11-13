package org.ecangi.agent

/** Persistent stage boundaries; no tools or external effects execute inside these stages. */
interface SwarmCheckpointStore {
    suspend fun load(taskId: String): SwarmCheckpointEntity?
    suspend fun save(entity: SwarmCheckpointEntity)
}

class RoomSwarmCheckpointStore(private val dao: SovereignDao) : SwarmCheckpointStore {
    override suspend fun load(taskId: String) = dao.swarmCheckpoint(taskId)
    override suspend fun save(entity: SwarmCheckpointEntity) {
        dao.upsertSwarmCheckpoint(entity)
        check(dao.swarmCheckpoint(entity.taskId) == entity) {
            "READ_AFTER_WRITE_FAILED: swarm checkpoint"
        }
    }
}

object SafeSwarmStages {
    val resumable = setOf("INIT", "RESEARCHED", "ANALYZED", "DRAFTED", "REVISING", "VERIFIED")
    fun canResume(stage: String): Boolean = stage in resumable
}
