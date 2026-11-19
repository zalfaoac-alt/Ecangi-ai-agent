package org.ecangi.agent.execution

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.iaaa.NativeToolCall
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DurableOwnerApprovalV73Test {
    @Test fun unrecognizedNaturalLanguageCreatesVisibleApproval() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, SovereignDatabase::class.java).build()
        try {
            val dao = db.unifiedTasks()
            dao.insert(UnifiedTaskEntity("v73-t1", "", "Open a phone app", "REASON_AND_ACT",
                "RUNNING", "", 1L, 1L, ""))
            val authorization = DurableOwnerApproval("v73-t1", dao, "Please help me on my phone")
            val call = NativeToolCall("v73-call", "navigate_device",
                """{"kind":"app","app_name":"Photos"}""")
            assertFalse(authorization.approved(call, JSONObject(call.arguments)))
            val pending = dao.approval("v73-t1")
            assertNotNull(pending)
            assertEquals("WAITING", pending?.state)
            assertEquals("navigate_device", pending?.tool)
            assertTrue(pending?.description?.startsWith("REVIEW ACTION:") == true)
        } finally { db.close() }
    }
    @Test fun explicitOwnerCommandRequiresNoSecondApprovalForNavigation() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, SovereignDatabase::class.java).build()
        try {
            val dao = db.unifiedTasks()
            dao.insert(UnifiedTaskEntity("v73-t2", "", "افتح التطبيق", "REASON_AND_ACT",
                "RUNNING", "", 1L, 1L, ""))
            val authorization = DurableOwnerApproval("v73-t2", dao, "افتح تطبيق الصور")
            val call = NativeToolCall("v73-call2", "navigate_device",
                """{"kind":"app","app_name":"Photos"}""")
            assertTrue(authorization.approved(call, JSONObject(call.arguments)))
            assertNull(dao.approval("v73-t2"))
        } finally { db.close() }
    }
}
