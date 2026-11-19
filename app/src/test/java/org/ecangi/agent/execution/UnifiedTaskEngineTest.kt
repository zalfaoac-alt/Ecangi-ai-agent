package org.ecangi.agent.execution

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.SovereignDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class UnifiedTaskRoutingTest {
    @Test fun routesSupportedImageCommandsToNativeMediaScanner() {
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("scan duplicate images"))
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("افحص الصور المكررة"))
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("احذف الصور المتطابقة"))
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("organize duplicate photos"))
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("How can I organize duplicate images?"))
    }
    @Test fun routesOtherRequestsToModelWithRealRegisteredTools() {
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("organize files"))
        assertEquals(UnifiedRoute.REASON_AND_ACT, UnifiedTaskRouting.route("what time is it"))
    }
    @Test fun marksRemovalAsReviewOnly() {
        assertTrue(UnifiedTaskRouting.requestsDestructiveMediaAction("احذف الصور المكررة"))
        assertTrue(UnifiedTaskRouting.requestsDestructiveMediaAction("Delete duplicate photos"))
        assertFalse(UnifiedTaskRouting.requestsDestructiveMediaAction("scan duplicate images"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UnifiedTaskLedgerTest {
    @Test fun taskAndApprovalPersistAndCannotBeClaimedTwice() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = "unified-test-" + System.nanoTime() + ".db"
        val first = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            val now = 1234L
            val dao = first.unifiedTasks()
            dao.insert(UnifiedTaskEntity("t1", "", "scan duplicate images",
                "MEDIA_SCAN", "QUEUED", "", now, now, ""))
            assertEquals("QUEUED", dao.get("t1")?.state)
            assertEquals(1, dao.transition("t1", "RUNNING", "", "", now + 1))
            assertEquals("RUNNING", dao.get("t1")?.state)
            assertTrue(dao.propose(UnifiedApprovalEntity("t1", "c1", "create_authorized_subfolder",
                """{"name":"Invoices"}""", "Create folder", "WAITING", now, "")) > 0)
            assertEquals(-1, dao.propose(UnifiedApprovalEntity("t1", "c2", "create_authorized_subfolder",
                """{"name":"Other"}""", "Create other", "WAITING", now, "")))
            assertEquals(1, dao.claim("t1"))
            assertEquals(0, dao.claim("t1"))
            assertEquals(1, dao.resolve("t1", "DENIED", "Denied by owner"))
        } finally { first.close() }
        val reopened = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            assertEquals("RUNNING", reopened.unifiedTasks().get("t1")?.state)
            assertEquals("DENIED", reopened.unifiedTasks().approval("t1")?.state)
        } finally { reopened.close(); app.deleteDatabase(name) }
    }
}
