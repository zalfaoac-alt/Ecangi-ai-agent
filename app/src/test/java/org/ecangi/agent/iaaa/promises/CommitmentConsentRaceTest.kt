package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class CommitmentConsentRaceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun disablingSourceDuringModelAnswerDoesNotSaveItsResult() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        val sentence = "I promised Karim the plan tomorrow."
        phone.notes = listOf(CommitmentFixtures.chat(sentence))
        phone.discovery = { JSONArray().put(JSONObject().put("sourceId", "chat-000001")
            .put("side", "OWED_BY_OWNER").put("party", "Karim").put("quote", sentence).put("certainty", "clear")) }
        phone.beforeAnswer = {
            phone.states.change {
                it.copy(settings = it.settings.copy(sources = it.settings.sources - CommitmentSource.CHATS))
            }
        }
        try { phone.engine().round() } catch (_: kotlinx.coroutines.CancellationException) {}
        assertTrue("Disabled chat source must not publish its in-flight answer", phone.register.load().isEmpty())
    }

    @Test fun disablingFilesDuringChatAnswerPreventsTheirReadAndModelDispatch() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        phone.notes = listOf(CommitmentFixtures.chat("An ordinary note."))
        phone.documents = listOf(CommitmentFixtures.chat("Private file evidence.")
            .copy(channel = CommitmentChannel.FILE, id = "file123"))
        phone.beforeAnswer = {
            phone.states.change {
                it.copy(settings = it.settings.copy(sources = it.settings.sources - CommitmentSource.FILES))
            }
        }
        try { phone.engine().round() } catch (_: kotlinx.coroutines.CancellationException) {}
        assertFalse("Revoked file source must not reach the model",
            phone.questions.any { "Private file evidence." in it })
    }

    @Test fun transientUnsuccessfulFileReadIsNotMarkedPermanentlyFinished() = runBlocking {
        val root = CommitmentFiles.Entry("content://home", "home", "home", true, 0, 0)
        val doc = CommitmentFiles.Entry("content://home/doc.txt", "doc", "doc.txt", false, 12, 30)
        var canRead = false
        val tree = object : CommitmentFiles.Tree {
            override fun root(picked: String) = root
            override fun children(picked: String, folder: CommitmentFiles.Entry) = listOf(doc)
            override fun copy(entry: CommitmentFiles.Entry, target: File): Boolean {
                if (!canRead) return false
                target.writeText("I promised Karim the plan.")
                return true
            }
        }
        val scanner = CommitmentFiles(tree, { it.readText() }, folder.root)
        val first = scanner.read(
            CommitmentState(CommitmentSettings(allowedFolders=setOf("home"))), CommitmentFixtures.NOW)
        assertEquals(SourceOutcome.PARTIAL, first.report.outcome)
        canRead = true
        val next = scanner.read(first.state, CommitmentFixtures.NOW + 3600000)
        assertEquals("Previously unreadable unchanged file must be recovered after access returns",
            1, next.threads.size)
    }

    @Test fun blockedParentAlsoBlocksASeparatelyPickedChild() = runBlocking {
        fun dir(id: String) = CommitmentFiles.Entry("content://$id", id, id, true, 0, 0)
        val parent = dir("work/private")
        val child = dir("work/private/payroll")
        val doc = CommitmentFiles.Entry("content://work/private/payroll/report.txt", "work/private/payroll/report.txt",
            "report.txt", false, 12, 30)
        val opened = mutableListOf<String>()
        val tree = object : CommitmentFiles.Tree {
            override fun root(picked: String) = if (picked == "parent") parent else child
            override fun children(picked: String, folder: CommitmentFiles.Entry) =
                if (folder.id == parent.id) listOf(child) else listOf(doc)
            override fun copy(entry: CommitmentFiles.Entry, target: File): Boolean {
                opened += entry.id
                target.writeText("Private payroll note.")
                return true
            }
        }
        val scanner = CommitmentFiles(tree, { it.readText() }, folder.root)
        scanner.read(CommitmentState(CommitmentSettings(allowedFolders=setOf("child"), blockedFolders=setOf("parent"))),
            CommitmentFixtures.NOW)
        assertTrue("A blocked parent must exclude its descendants, even when independently picked", opened.isEmpty())
    }

    @Test fun longChatTailIsNotSilentlyDiscarded() {
        val tail = "I promised Karim the report tomorrow."
        val msg = org.ecangi.agent.cleanv2.components.ChatMessage("user", "filler ".repeat(5000) + tail,
            CommitmentFixtures.NOW - 1)
        val chat = org.ecangi.agent.cleanv2.ChatSession("session-1", "Note", listOf(msg), CommitmentFixtures.NOW)
        var state = CommitmentState()
        val seen = mutableListOf<String>()
        repeat(3) {
            val read = CommitmentChats.read(listOf(chat), state, CommitmentFixtures.NOW + it)
            seen += read.threads.flatMap { it.texts }.map { it.body }
            state = read.state
        }
        assertTrue("The tail of an accepted long chat must eventually be read", seen.any { tail in it })
    }

    @Test fun aQuestionFromTheWaitingPartyCannotProveFulfilment() {
        val row = CommitmentFixtures.row("a1")
        val quote = "Did I receive the list?"
        val thread = CommitmentFixtures.mail(row, quote, false)
        val result = JSONObject().put("changes", JSONArray().put(JSONObject().put("id", row.id)
            .put("sourceId", "message_later").put("quote", quote).put("change", "FULFILLED")
            .put("certainty", "clear")))
        val after = CommitmentReconciler.apply(listOf(row), thread, result.toString(), true, CommitmentFixtures.NOW)
            .single()
        assertEquals("A question is not positive evidence that a commitment was fulfilled",
            PromiseStatus.OPEN, after.status)
    }
}
