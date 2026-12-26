package org.ecangi.agent.e2e

import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.PhoneFull
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.SqliteVault
import org.ecangi.agent.iaaa.perf.PhoneRoom
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom

/** REL-16: the real database has no room to grow, and the phone says its space is short. */
@RunWith(AndroidJUnit4::class)
class PhoneFullDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val room = PhoneRoom.free

    private val database: SQLiteDatabase get() = SqliteVault::class.java.getDeclaredField("db")
        .apply { isAccessible = true }.get(SecureJson.vault) as SQLiteDatabase

    @After fun roomAgain() {
        PhoneRoom.free = room
        database.setMaximumSize(ROOMY)
    }

    private fun chat(id: String, text: String) = ChatSession(id, "Chat $id",
        listOf(ChatMessage("user", text, 1), ChatMessage("assistant", "Kept", 2)), 2)

    /** Words that cannot be made smaller. */
    private fun heavy() = Base64.encodeToString(ByteArray(6_000_000).also(SecureRandom()::nextBytes), Base64.NO_WRAP)

    @Test fun aFullDatabaseRefusesTheNewChatAndKeepsTheOldOnes() {
        val old = chat("old", "The words he already has")
        assertTrue(ChatHistoryManager.saveSessions(app, listOf(old)))
        database.setMaximumSize(1)   // SQLite then holds the file at the size it has
        val large = chat("new", heavy())
        assertFalse("a full phone must not be called saved", ChatHistoryManager.saveSessions(app, listOf(old, large)))
        assertEquals(listOf("old"), ChatHistoryManager.loadSessions(app).map { it.id })
        assertEquals("The words he already has", ChatHistoryManager.loadSessions(app).single().messages.first().content)
        database.setMaximumSize(ROOMY)
        assertTrue("space came back and it is saved", ChatHistoryManager.saveSessions(app, listOf(old, large)))
        assertEquals(setOf("old", "new"), ChatHistoryManager.loadSessions(app).map { it.id }.toSet())
    }

    @Test fun heIsToldBeforeAnythingIsLost() {
        assertTrue(compose.onAllNodesWithText(PhoneFull.bar()).fetchSemanticsNodes().isEmpty())
        PhoneRoom.free = { PhoneRoom.LOW - 1 }
        compose.activityRule.scenario.recreate()
        compose.waitUntil(20_000) { compose.onAllNodesWithText(PhoneFull.bar()).fetchSemanticsNodes().isNotEmpty() }
    }

    private companion object { const val ROOMY = 4L * 1024 * 1024 * 1024 }
}
