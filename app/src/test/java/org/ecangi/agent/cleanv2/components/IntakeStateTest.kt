package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.FileIntake
import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class IntakeStateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun nothingChosenLeavesNoLineAndNoMessage() = runBlocking {
        val state = IntakeState()
        assertEquals(emptyList<String>() to "", state.receive(FakePhone(folder.root), emptyList()))
        assertEquals("", state.line)
        assertFalse(state.receiving)
    }

    @Test fun oneRefusedFileNeverHidesTheOthers() = runBlocking {
        val (names, problems) = IntakeState().all(listOf("a.txt", "b.apk", "c.txt"), { it }, {}) { file, _ ->
            if (file == "b.apk") throw FileIntake.Refused(FileIntake.Problem.UNSUPPORTED) else file
        }
        assertEquals(listOf("a.txt", "c.txt"), names)
        assertEquals(1, problems.size)
        assertTrue(problems.single().contains("b.apk"))
    }

    /** ATT-17: a cloud app that never answers cannot hold the message box; its late file is thrown away. */
    @Test fun stopEndsTheWaitAtOnceAndALateFileIsThrownAway() = runBlocking {
        val state = IntakeState()
        val waiting = CountDownLatch(1); val answer = CountDownLatch(1)
        val thrown = LinkedBlockingQueue<String>()
        val result = async(Dispatchers.Default) {
            state.all(listOf("first.txt", "cloud.pdf", "never.txt"), { it }, thrown::add) { file, intake ->
                if (file == "cloud.pdf") { waiting.countDown(); answer.await(); assertFalse(intake.active) }
                file
            }
        }
        assertTrue(waiting.await(10, TimeUnit.SECONDS) && state.receiving)
        state.stop()
        val (names, problems) = withTimeout(10_000) { result.await() }
        assertEquals("what had arrived is kept", listOf("first.txt"), names)
        assertEquals(1, problems.size)
        assertEquals("", state.line)
        answer.countDown()
        assertEquals("cloud.pdf", thrown.poll(10, TimeUnit.SECONDS))
    }

    @Test fun aScreenThatIsGoneLeavesNoFileBehind() = runBlocking {
        val waiting = CountDownLatch(1); val answer = CountDownLatch(1)
        val thrown = LinkedBlockingQueue<String>()
        val screen = launch(Dispatchers.Default) {
            IntakeState().all(listOf("a.txt", "b.txt"), { it }, thrown::add) { file, _ ->
                if (file == "b.txt") { waiting.countDown(); answer.await() }
                file
            }
        }
        assertTrue(waiting.await(10, TimeUnit.SECONDS))
        screen.cancelAndJoin(); answer.countDown()
        assertEquals(setOf("a.txt", "b.txt"), setOf(thrown.poll(10, TimeUnit.SECONDS),
            thrown.poll(10, TimeUnit.SECONDS)))
    }

    @Test fun progressTellsTheWholeSizeWhenItIsKnown() = speaking("en") {
        assertEquals("Receiving a.pdf: 1.0 MB of 3.0 MB", IntakeState.progress("a.pdf", 1_048_576, 3_145_728))
        assertEquals("Receiving a.pdf: 1.0 MB", IntakeState.progress("a.pdf", 1_048_576, null))
    }

    /** ATT-18: a file taken off before sending leaves the phone; one that belongs to a message stays. */
    @Test fun aRemovedFileGoesUnlessAMessageHoldsIt() {
        val phone = FakePhone(folder.root)
        val docs = File(phone.filesDir, "documents").apply { mkdirs() }
        listOf("new.pdf", "sent.pdf").forEach { File(docs, it).writeText("x") }
        val outside = File(phone.filesDir, "keep.json").apply { writeText("x") }
        val chats = listOf(ChatSession("1", "t", listOf(ChatMessage("user", "q", attachment = "sent.pdf")), 1))
        listOf("new.pdf", "sent.pdf", "../keep.json").forEach { IntakeState.discard(phone, it, chats) }
        assertFalse(File(docs, "new.pdf").exists())
        assertTrue(File(docs, "sent.pdf").exists() && outside.exists())
    }

    /** ATT-17: the file arrived in the same moment as Stop: it is not attached, and it does not stay on the phone. */
    @Test fun aFileThatArrivesInTheMomentOfStopIsNotAttached() = runBlocking {
        val state = IntakeState()
        val thrown = LinkedBlockingQueue<String>()
        val (names, problems) = state.all(listOf("a.txt"), { it }, thrown::add) { file, _ -> state.stop(); file }
        assertEquals(emptyList<String>(), names)
        assertEquals(1, problems.size)
        assertEquals("a.txt", thrown.poll(10, TimeUnit.SECONDS))
    }
}
