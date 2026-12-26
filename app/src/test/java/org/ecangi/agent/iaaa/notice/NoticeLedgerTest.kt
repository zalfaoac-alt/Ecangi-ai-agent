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
}
