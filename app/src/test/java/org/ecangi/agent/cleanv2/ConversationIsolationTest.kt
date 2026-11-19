package org.ecangi.agent.cleanv2

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.ChatLine
import org.ecangi.agent.RoomChatRepository
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ConversationIsolationTest {
    @Test fun separateChatsKeepTheirHistoryAndEditableTitles() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = RoomChatRepository(app)
        val first = repo.create("Project one")
        val second = repo.create("Project two")
        repo.append(first.id, ChatLine("user", "First project private question"))
        repo.append(second.id, ChatLine("user", "Second project private question"))
        assertEquals(listOf("First project private question"),
            repo.read(first.id).first().map { it.content })
        assertEquals(listOf("Second project private question"),
            repo.read(second.id).first().map { it.content })
        repo.rename(second.id, "Renamed project")
        assertEquals("Renamed project",
            repo.list().first().first { it.id == second.id }.title)
    }
}
