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
            BackupSight.look(model { ModelTurn("a cat") }, "One", "QQ==", "?"))
        assertNull(BackupSight.look(model { throw IOException("x") }, "One", "QQ==", "?"))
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
}
