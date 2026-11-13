package org.ecangi.agent

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BrainRoomTest {
    @Test fun remembersAndRetrievesOnlyThreeRelatedCompletedTasks() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val memory = LongTermMemory(db.dao())
            memory.remember("cherry export planning", "first result", taskId = "t1")
            memory.remember("cherry orchard inventory", "second result", taskId = "t2")
            memory.remember("cherry quality grading", "third result", taskId = "t3")
            memory.remember("cherry logistics documents", "fourth result", taskId = "t4")
            memory.remember("completely unrelated topic", "no match", taskId = "t5")
            val relevant = memory.recall("cherry shipment")
            assertEquals(3, relevant.size)
            assertTrue(relevant.all { it.contains("cherry") })
            assertTrue(relevant.none { it.contains("unrelated") })
        } finally { db.close() }
    }
    @Test fun persistedCheckpointReadAfterWriteAndReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val store = RoomSwarmCheckpointStore(db.dao())
            val state = SwarmCheckpointEntity("task", "goal", "research", "", "", "", 0,
                "RESEARCHED", 10)
            store.save(state)
            assertEquals(state, RoomSwarmCheckpointStore(db.dao()).load("task"))
        } finally { db.close() }
    }
    @Test fun onlyPreToolCheckpointMayRequeueInterruptedTask() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = PersistentTaskEngine(context)
        val db = SovereignDatabase.get(context)
        val task = engine.enqueue("checkpoint-requeue-" + System.nanoTime())
        engine.start(task.id)
        db.dao().upsertSwarmCheckpoint(SwarmCheckpointEntity(task.id, task.request,
            "research", "", "", "", 0, "RESEARCHED", 10))
        assertEquals(1, engine.requeueSafeInterrupted(task.id))
        assertEquals(0, engine.requeueSafeInterrupted(task.id))
        assertEquals(TaskState.QUEUED, engine.list().first().first { it.id == task.id }.state)
        val other = engine.enqueue("checkpoint-unsafe-" + System.nanoTime())
        engine.start(other.id)
        db.dao().upsertSwarmCheckpoint(SwarmCheckpointEntity(other.id, other.request,
            "research", "analysis", "draft", "", 0, "TOOL_HANDOFF", 20))
        assertEquals(0, engine.requeueSafeInterrupted(other.id))
        assertEquals(1, engine.recoverInterrupted(other.id))
        assertEquals(TaskState.FAILED, engine.list().first().first { it.id == other.id }.state)
    }
}
