package org.ecangi.agent.cleanv2

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.ChatLine
import org.ecangi.agent.RoomChatRepository
import org.ecangi.agent.SovereignDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CleanChatViewModelTest {
    @Test fun sendReceivesAndPersistsInRoom() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = RoomChatRepository(app)
        val vm = CleanChatViewModel(app, repo, useUnifiedEngine = false) { prompt, history ->
            assertTrue(history.isEmpty())
            assertEquals("Hello", prompt)
            "Hello from Clean V2"
        }
        // Drive Android main-looper tasks for ViewModel initialization.
        repeat(50) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            delay(20)
        }
        vm.input("Hello")
        vm.send()
        repeat(100) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (vm.state.value.lines.size == 2) return@repeat
            delay(20)
        }
        assertEquals(listOf("user", "assistant"), vm.state.value.lines.map { it.role })
        assertEquals("Hello from Clean V2", vm.state.value.lines.last().content)
        val chats = repo.list().first()
        val saved = repo.read(chats.first { it.title == "Clean V2" }.id).first()
        assertEquals(2, saved.size)
        assertEquals("Hello", saved[0].content)
        assertEquals("Hello from Clean V2", saved[1].content)
        val reopened = CleanChatViewModel(app, repo, useUnifiedEngine = false) { prompt, history ->
            assertEquals("Follow-up", prompt)
            assertEquals(listOf("user", "assistant"), history.map { it.role })
            assertEquals("Hello", history[0].content)
            "Follow-up answer"
        }
        repeat(50) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            delay(20)
        }
        assertEquals(2, reopened.state.value.lines.size)
        reopened.input("Follow-up")
        reopened.send()
        repeat(100) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (reopened.state.value.lines.size == 4) return@repeat
            delay(20)
        }
        assertEquals(4, repo.read(chats.first { it.title == "Clean V2" }.id).first().size)
    }
}
