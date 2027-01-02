package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** PRC-14: he can read everything he gave Eagle without Eagle, and no password goes with it. */
class ReadableCopyTest {
    private val at = 1_766_750_000_000L   // 2025-12-26
    private fun chat(id: String, title: String, words: String, trashed: Boolean = false) =
        ChatSession(id, title, listOf(ChatMessage("user", words, at), ChatMessage("assistant", "answer $id", at)), at,
        trashed)

    private fun parts(data: ReadableCopy.Data): Map<String, String> {
        val out = ByteArrayOutputStream().also { ReadableCopy.write(data, it) }
        return ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map {
                it.name to zip.readBytes().toString(Charsets.UTF_8) }.toList().toMap()
        }
    }

    private val data = ReadableCopy.Data(
        listOf(chat("1", "عقد", "كلمة السر: hunter2secret"), chat("2", "عقد", "second"),
        chat("3", "../x", "third", trashed = true)),
        listOf(FactStore.Fact("f", "يحب القهوة", FactStore.Kind.FACT, at, at, project = "بيت")),
        listOf(SovereignMemory.Entry("n", "موعد", "الطبيب", at)),
        listOf(ProjectStore.Project("p", "بيت", "هدف", "", ProjectStore.Stage.DRAFT, ProjectStore.Status.ACTIVE,
            listOf(ProjectStore.Entry("e", "task", "شراء الدهان", at, "2026-01-02")), emptyList(), at)),
        listOf(SourceLedger.Entry("s", "https://example.com/a?token=abc123", at / 1000, 200, "h", 1)))

    @Test fun everyChatFactNoteProjectAndPageIsInIt() = speaking("en") {
        val parts = parts(data)
        assertEquals("two chats with one title are two files, a trashed one too", 3, parts.keys.count { '/' in it })
        assertTrue(parts.keys.none { ".." in it })
        val all = parts.values.joinToString("\n")
        listOf("second", "third", "answer 1", "يحب القهوة", "بيت", "موعد", "الطبيب", "شراء الدهان", "2026-01-02",
            "example.com").forEach { assertTrue(it, it in all) }
        assertTrue("a fact keeps its project", all.lines().any { "يحب القهوة" in it && it.endsWith(
            "From project: بيت") })
        assertTrue("the page has its real day", "2025-12-26 · https://example.com" in all)
    }

    @Test fun noPasswordOrKeyIsInIt() {
        val all = parts(data).values.joinToString("\n")
        assertFalse("hunter2secret" in all)
        assertFalse("abc123" in all)
        val card = data.copy(facts = listOf(FactStore.Fact("c", "بطاقتي 4111 1111 1111 1111", FactStore.Kind.FACT, at,
            at)))
        assertFalse(parts(card).values.any { "4111 1111 1111 1111" in it })
    }

    @Test fun factProjectNamesAndAttachmentNamesAreRedactedInReadableCopy() {
        val fact = data.facts.single().copy(project = "project api_key=SYNTHETIC_PROJECT")
        val chat = data.chats.first().copy(messages = listOf(ChatMessage("user", "ordinary text", at,
            attachment = "api_key=SYNTHETIC_ATTACHMENT.pdf")))
        val contents = parts(data.copy(facts = listOf(fact), chats = listOf(chat))).values.joinToString("\n")
        assertFalse("project credential leaked", "SYNTHETIC_PROJECT" in contents)
        assertFalse("attachment credential leaked", "SYNTHETIC_ATTACHMENT" in contents)
        assertTrue("ordinary data retained", "ordinary text" in contents && "يحب القهوة" in contents)
    }

    @Test fun anEmptyEagleStillGivesAFileThatOpens() =
        assertEquals(1, parts(ReadableCopy.Data(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())).size)

    @Test fun legacyCredentialSlotsAndNoteKeysCannotLeakThroughBothReadableMemoryExports() {
        val opaque = "violet test fixture 731"
        val secret = FactStore.Fact("legacy", opaque, FactStore.Kind.FACT, at, at, slot = "api_key")
        val note = SovereignMemory.Entry("legacy-note", "client_secret", "cedar test fixture 593", at)
        val copy = data.copy(facts = data.facts + secret, notes = data.notes + note)
        val zip = parts(copy).values.joinToString("\n")
        val plain = org.ecangi.agent.iaaa.deepmemory.BackupContent.markdown(copy.facts, copy.chats)
        assertFalse(opaque in zip)
        assertFalse(opaque in plain)
        assertFalse("cedar test fixture 593" in zip)
        assertTrue("يحب القهوة" in zip && "يحب القهوة" in plain)
    }

}
