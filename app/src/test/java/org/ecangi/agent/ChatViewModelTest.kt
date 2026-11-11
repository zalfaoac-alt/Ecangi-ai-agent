package org.ecangi.agent

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import io.mockk.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ChatViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    @Test fun submitClearsInputAndEnqueuesDeferredTask() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = mockk<RoomChatRepository>()
        val engine = mockk<PersistentTaskEngine>()
        val chat = Conversation("chat-test", "New chat", 0L)
        every { repo.list() } returns flowOf(listOf(chat))
        every { repo.read(any()) } returns flowOf(emptyList())
        every { engine.list() } returns flowOf(emptyList())
        coEvery { engine.enqueueWithMessage("chat-test", "hello") } returns
            PersistentTask("id1", "hello", TaskState.QUEUED, "", "", chatId = "chat-test")
        val vm = ChatViewModel(app, SavedStateHandle(mapOf("chatId" to "chat-test")), repo, engine,
            providerReady = { true },
            executeChat = { _, _ -> AgentResult("Queued", listOf("DEFERRED_TOOL:send_sms"), true) })
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { }
        }
        vm.message("hello")
        assertEquals("hello", vm.state.value.message)
        var enqueued: PersistentTask? = null
        vm.submit({ task, _ -> enqueued = task }, "fake-key")
        assertEquals("", vm.state.value.message)
        assertEquals("hello", enqueued?.request)
        coVerify(exactly = 1) { engine.enqueueWithMessage("chat-test", "hello") }
        collector.cancel()
    }
}
