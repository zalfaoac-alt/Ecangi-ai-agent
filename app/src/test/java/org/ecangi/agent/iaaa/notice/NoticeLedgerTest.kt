package org.ecangi.agent.iaaa.notice

import java.io.File
import javax.crypto.KeyGenerator
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NoticeLedgerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
    private val file get() = File(tmp.root, "notices.json")
    private fun row(name: String, at: Long = 1) =
        NoticeLedger.Row(name, NoticeKind.TASKS, 7, "mark", NoticeState.POSTED, at,
        title = "secret title", body = "secret body", place = NoticePlace.TASK, about = "t1")

    @Before fun sealed() { DeviceKey.override = { key } }
    @After fun free() { DeviceKey.override = null }

    @Test fun aNoticeIsStillKnownByANewReaderAndItsWordsAreNotInTheFile() {
        NoticeLedger(file).put(row("a"))
        assertEquals(listOf(row("a")), NoticeLedger(file).all())
        assertFalse(file.readText(Charsets.ISO_8859_1).contains("secret"))
    }

    @Test fun oneRowForEachNoticeAndTheWordsGoWhenItIsOver() {
        val ledger = NoticeLedger(file)
        ledger.put(row("a")); ledger.put(row("b")); ledger.put(row("a", at = 2))
        assertEquals(listOf("b", "a"), ledger.all().map { it.key })
        ledger.close("a", NoticeState.OPENED, now = 9)
        assertEquals(row("a").copy(state = NoticeState.OPENED, at = 9, title = "", body = ""), ledger.row("a"))
        ledger.close("a", NoticeState.WITHDRAWN, now = 10)
        assertEquals("what he did stays the outcome", NoticeState.OPENED, ledger.row("a")?.state)
        assertNull(ledger.row("none"))
    }

    @Test fun itStaysShort() {
        val ledger = NoticeLedger(file)
        repeat(125) { ledger.put(row("k$it")) }
        assertEquals(120, ledger.all().size)
        assertEquals("k124", ledger.all().last().key)
    }

    @Test fun aKindOfAnotherVersionIsLeftOutAndAnUnknownPlaceOpensTheChat() {
        val saved = NoticeLedger.encode(row("a"))
        assertNull(NoticeLedger.decode(JSONObject(saved.toString()).put("kind", "FUTURE")))
        assertEquals(NoticePlace.CHAT, NoticeLedger.decode(JSONObject(saved.toString()).put("place", "FUTURE"))?.place)
        assertTrue(NoticeLedger(File(tmp.root, "none.json")).all().isEmpty())
    }

    /** Dot, NTF-R1(b): an old sweep that arrives late must not close the notice that took its place. */
    @Test fun oldDismissCannotCloseNewOccurrence() {
        val ledger = NoticeLedger(file)
        ledger.put(row("a").copy(mark = "old", token = "1"))
        ledger.put(row("a", at = 2).copy(mark = "new", token = "2"))
        ledger.close("a", NoticeState.DISMISSED, token = "1")
        assertEquals(row("a", at = 2).copy(mark = "new", token = "2"), ledger.row("a"))
        ledger.close("a", NoticeState.DISMISSED, token = "")
        assertEquals("a sweep that names no posting closes none", NoticeState.POSTED, ledger.row("a")?.state)
        ledger.close("a", NoticeState.OPENED, token = "2")
        assertEquals(NoticeState.OPENED, ledger.row("a")?.state)
    }

    @Test fun onlyTheCurrentGenerationCanAcquirePresentationEvidence() {
        val ledger = NoticeLedger(file)
        val old = row("a").copy(token = "old", reason = Notices.UNCONFIRMED)
        assertTrue(ledger.put(old))
        val current = row("a", at = 2).copy(token = "current", reason = Notices.UNCONFIRMED)
        assertTrue(ledger.put(current))
        assertTrue(ledger.observe("a", "old"))
        assertEquals(current, ledger.row("a"))
        assertTrue(ledger.observe("a", "current"))
        assertEquals(current.copy(reason = Notices.PRESENTED), ledger.row("a"))
        assertTrue(ledger.close("a", NoticeState.DISMISSED, token = "current"))
        assertTrue(ledger.observe("a", "current"))
        assertEquals(NoticeState.DISMISSED, ledger.row("a")?.state)
        assertEquals("", ledger.row("a")?.reason)
    }

    /** Dot, NTF-R4: nothing is overwritten without the key, the failure is told, and it is made good later. */
    @Test fun withoutTheKeyNothingIsClaimedOrOverwrittenAndItIsWrittenLater() {
        assertTrue(NoticeLedger(file).put(row("a")))
        val before = file.readBytes()
        DeviceKey.override = { null }
        assertFalse(NoticeLedger(file).put(row("b")))
        assertFalse(NoticeLedger(file).close("a", NoticeState.DISMISSED, now = 9))
        assertFalse(NoticeLedger(file).settle())
        assertTrue("the sealed file is as it was", before.contentEquals(file.readBytes()))
        assertEquals("still known, so it is not said twice", row("b"), NoticeLedger(file).row("b"))
        DeviceKey.override = { key }
        assertTrue(NoticeLedger(file).settle())
        assertEquals(listOf(NoticeState.DISMISSED, NoticeState.POSTED), NoticeLedger(file).all().map { it.state })
        assertTrue(NoticeLedger(file).settle())
    }

    @Test fun aWriteThatFailsIsToldAndNotLost() {
        val folder = File(tmp.root, "gone")
        folder.writeText("a file where the folder should be")
        val ledger = NoticeLedger(File(folder, "notices.json"))
        assertFalse(ledger.put(row("a")))
        assertTrue(folder.delete())
        assertTrue(ledger.settle())
        assertEquals(listOf(row("a")), ledger.all())
    }
    @Test fun terminalRowsCannotRetainOldNotificationWordsEvenFromSealedHistory() {
        val stale = row("old").copy(state = NoticeState.DISMISSED)
        val legacy = NoticeLedger.encode(stale).put("title", "old private heading")
            .put("body", "old private text")
        org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, org.json.JSONArray().put(legacy).toString())
        val reopened = NoticeLedger(file)
        assertEquals("", reopened.row("old")!!.title)
        assertEquals("", reopened.row("old")!!.body)
        assertTrue(reopened.put(row("new").copy(state = NoticeState.OFF)))
        assertEquals("", reopened.row("new")!!.body)
        val stored = org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file)!!
        assertFalse(stored.contains("old private"))
        assertFalse(stored.contains("secret body"))
    }

}
