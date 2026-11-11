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
class ChatViewModelStateTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    private fun createModel(): ChatViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = mockk<RoomChatRepository>()
        val engine = mockk<PersistentTaskEngine>()
        every { repo.list() } returns flowOf(listOf(Conversation("chat-1", "Test", 0L)))
        every { repo.read(any()) } returns flowOf(emptyList())
        every { engine.list() } returns flowOf(emptyList())
        return ChatViewModel(
            app = app,
            savedStateHandle = SavedStateHandle(mapOf("chatId" to "chat-1")),
            chatRepo = repo,
            taskEngine = engine,
            providerReady = { true },
            executeChat = { _, _ -> AgentResult("Test response", emptyList(), true) }
        )
    }

    @Test fun messageUpdatesUiState() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.message("Hello Ignacio")
        assertEquals("Hello Ignacio", vm.state.value.message)
        collector.cancel()
    }

    @Test fun partialVoiceDoesNotOverwriteTypedMessage() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.message("Typed text")
        vm.partialVoice("Unconfirmed voice")
        assertEquals("Typed text", vm.state.value.message)
        assertEquals("Unconfirmed voice", vm.partialVoice.value)
        collector.cancel()
    }

    @Test fun finalVoiceAppendsAndClearsPartialVoice() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.message("Hello")
        vm.partialVoice("temporary")
        vm.finalVoice("Ignacio")
        assertEquals("Hello Ignacio", vm.state.value.message)
        assertEquals("", vm.partialVoice.value)
        collector.cancel()
    }

    @Test fun blankFinalVoiceDoesNotModifyMessage() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.message("Existing")
        vm.finalVoice(" ")
        assertEquals("Existing", vm.state.value.message)
        collector.cancel()
    }

    @Test fun statusChangesAreObservable() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.status("AGENT_STOPPED")
        assertEquals("AGENT_STOPPED", vm.state.value.status)
        collector.cancel()
    }

    @Test fun chatSelectionUpdatesCurrentChatId() = runTest {
        val vm = createModel()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect {} }
        vm.loadChat("chat-2")
        assertEquals("chat-2", vm.state.value.currentChatId)
        collector.cancel()
    }
}
