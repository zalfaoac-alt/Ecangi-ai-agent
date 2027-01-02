package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.spend.SpendMeter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BackupSightTest {
    private fun model(reply: () -> ModelTurn) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            assertEquals(0, tools.length())
            return reply()
        }
    }

    @Test fun geminiComesFirstAndItsErrorIsKeptWhenNobodyElseCanRead() = runBlocking {
        assertEquals("gemini", BackupSight.first({ "gemini" }) { error("not asked") })
        assertEquals("backup", BackupSight.first({ throw IOException("down") }) { "backup" })
        assertEquals("down", runCatching { BackupSight.first({ throw IOException("down") }) { null } }
            .exceptionOrNull()?.message)
    }

    @Test fun stopIsNotAReasonToAskAnotherModel() = runBlocking {
        val e = runCatching { BackupSight.first({ throw CancellationException("stop") }) { "backup" } }
        assertTrue(e.exceptionOrNull() is CancellationException)
    }

    @Test fun theOwnerSeesWhichModelReadThePicture() = runBlocking {
        assertEquals("[Read by One, not by Gemini]\na cat",
            BackupSight.look(model { ModelTurn("a cat") }, "One", listOf("QQ=="), "?"))
        assertNull(BackupSight.look(model { throw IOException("x") }, "One", listOf("QQ=="), "?"))
    }

    @Test fun aReachedGeminiBudgetIsNotSpentElsewhere() = runBlocking {
        var asked = false
        val e = runCatching { BackupSight.first({ throw SpendMeter.BudgetReached("gemini", "reached") }) {
            asked = true
            "backup"
        } }.exceptionOrNull()
        assertEquals("reached", e?.message)
        assertTrue(!asked)
    }

    /** IMG-01, 07: the second reader gets every piece of a long picture and the whole question. */
    @Test fun theSecondReaderGetsAllPiecesAndTheWholeQuestion() = runBlocking {
        val asked = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(messages.toString())
        }
        val sent = BackupSight.look(asked, "One", listOf("QQ==", "Qg=="), "x".repeat(3000) + " the end")!!
        assertEquals(2, Regex("image_url\"").findAll(sent).count() / 2)
        assertTrue("the end" in sent && "2 parts" in sent)
    }

    @Test fun aMindThatSeesGoesOnWithoutADescriptionAndABlindOneDoesNot() = runBlocking {
        assertEquals("a bill", BackupSight.described(true) { "a bill" })
        assertTrue(BackupSight.described(true) { throw IOException("down") }.startsWith("(No description"))
        assertEquals("down", runCatching { BackupSight.described(false) { throw IOException("down") } }
            .exceptionOrNull()?.message)
        assertTrue(runCatching { BackupSight.described(true) { throw CancellationException("stop") } }
            .exceptionOrNull() is CancellationException)
    }
}
