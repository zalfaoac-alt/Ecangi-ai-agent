package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test fun theWholeChatIsWrittenInOrderWithNamesOfItsFiles() {
        val chat = ChatSession("1", "تقرير المبيعات", listOf(
            ChatMessage("user", "لخّص الملف", 1_000L, attachment = "sales.pdf"),
            ChatMessage("assistant", "المجموع 500\uE000", 2_000L, outputs = listOf("summary.docx"))), 2_000L)
        val text = speaking("ar") { ChatExport.markdown(chat) }
        assertTrue(text, text.startsWith("# تقرير المبيعات\n\n## أنت · 1970-01-01"))
        assertTrue(text, text.indexOf("sales.pdf") < text.indexOf("## Eagle") && text.contains("- 📎 summary.docx"))
        assertFalse(text, text.contains('\uE000'))
        assertTrue(speaking("fr") { ChatExport.markdown(chat) }.contains("## Vous · "))
    }

    /** CHT-14: what goes out is counted before it leaves, secrets are out, and file names are his choice. */
    @Test fun aSharedCopyHidesSecretsAndCanLeaveFileNamesOut() {
        val chat = ChatSession("1", "شيء", listOf(
            ChatMessage("user", "password: Hunter2xyz", 1_000L, attachment = "bank.pdf"),
            ChatMessage("assistant", "تم", 2_000L)), 2_000L)
        assertEquals(ChatExport.Summary(messages = 2, hidden = 1, files = 1), ChatExport.summary(chat))
        val text = ChatExport.markdown(chat, withFileNames = false)
        assertFalse(text, text.contains("Hunter2xyz") || text.contains("bank.pdf"))
    }

    @Test fun aSharedCopyAlsoMasksSensitiveAttachmentAndOutputNames() {
        val chat = ChatSession("fake", "Trial", listOf(
            ChatMessage("user", "Please summarize", 1_000L, attachment = "api_key=SYNTHETIC_ALPHA.pdf",
                moreAttachments = listOf("ordinary.pdf")),
            ChatMessage("assistant", "Done", 2_000L, outputs = listOf("password=SYNTHETIC_BETA.txt", "summary.docx"))),
                2_000L)
        val text = speaking("en") { ChatExport.markdown(chat) }
        assertFalse("attachment credential leaked", "SYNTHETIC_ALPHA" in text)
        assertFalse("output credential leaked", "SYNTHETIC_BETA" in text)
        assertTrue("ordinary names retained", "ordinary.pdf" in text && "summary.docx" in text)
        assertEquals(4, ChatExport.summary(chat).files)
    }

    @Test fun unlabelledCredentialShapesAndClientSecretNamesAreRedactedAcrossExportFields() {
        val token = "ghp_SYNTHETIC_abcdefghijklmnopqrstuv"
        val opaque = "SYNTHETIC_CLIENT_VALUE_8521"
        val chat = ChatSession("fake", "Export $token", listOf(
            ChatMessage("user", "ordinary content", 1_000L,
                attachment = "client_secret=$opaque.pdf", moreAttachments = listOf("ordinary.pdf")),
            ChatMessage("assistant", "Result: $token", 2_000L, outputs = listOf("summary.docx"))), 2_000L)
        val text = speaking("en") { ChatExport.markdown(chat) }
        assertFalse("token in title or content", token in text)
        assertFalse("opaque credential in attachment name", opaque in text)
        assertTrue("ordinary file and words retained", "ordinary.pdf" in text && "ordinary content" in text)
    }

    @Test fun theFileNameIsSafeOnAnyPhone() {
        assertEquals("ملخص 2026 2026-12-26.md", ChatExport.fileName("ملخص: 2026/", "2026-12-26"))
        assertEquals("Eagle 2026-12-26.md", ChatExport.fileName("???", "2026-12-26"))
    }

    @Test fun aChatExportIsProtectedFromCleanupWhileItsOwnStagingFileIsActive() {
        val exported = ChatExport.save(folder.root, "report.md", "complete synthetic text") { active ->
            assertTrue(active.setLastModified(1))
            org.ecangi.agent.iaaa.StorageRecovery.sweepUnfinished(listOf(folder.root), 5_000_000)
        }
        assertEquals("complete synthetic text", exported.readText())
    }

    @Test fun twoExportsStartingWithTheSameAvailableNameBothKeepTheirContent() {
        val ready = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        val unit = java.util.concurrent.TimeUnit.SECONDS
        try {
            val first = pool.submit<java.io.File> {
                ChatExport.save(folder.root, "report.md", "one") {
                    ready.countDown()
                    check(release.await(5, unit))
                }
            }
            assertTrue(ready.await(5, unit))
            val second = ChatExport.save(folder.root, "report.md", "two")
            release.countDown()
            val a = first.get(5, unit)
            assertTrue(a != second)
            assertEquals("one", a.readText())
            assertEquals("two", second.readText())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    /** CHT-15: two chats with the same title on the same day are two files; the same words are not written twice. */
    @Test fun anExportNeverReplacesAnother() {
        val first = ChatExport.save(folder.root, "Rent 2026-12-26.md", "one")
        val second = ChatExport.save(folder.root, "Rent 2026-12-26.md", "two")
        assertEquals("Rent 2026-12-26.md" to "Rent 2026-12-26-2.md", first.name to second.name)
        assertEquals("one" to "two", first.readText() to second.readText())
        assertEquals(second, ChatExport.save(folder.root, "Rent 2026-12-26.md", "two"))
        assertEquals("nothing half-written stays", 2, folder.root.list()!!.size)
    }

    @Test fun exportedResearchRetainsReadableEvidenceWarningsAndInterruptedAnswerLabel() {
        val chat = ChatSession("fixture", "Research", listOf(
            ChatMessage("assistant", "First claim.\uE000 Second result.\uE001", 1000,
                unverifiedLabel = "Synthetic partial result")), 1000)
        val text = speaking("en") { ChatExport.markdown(chat) }
        assertTrue("unsupported flag lost", "Not supported" in text)
        assertTrue("derived flag lost", "Calculation" in text)
        assertTrue("partial result label lost", "Synthetic partial result" in text)
        assertFalse(text.contains('\uE000') || text.contains('\uE001'))
    }

}
