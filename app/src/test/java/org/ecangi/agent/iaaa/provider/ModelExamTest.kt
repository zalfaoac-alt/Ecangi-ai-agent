package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class ModelExamTest {
    private val good = ModelTurn(null, listOf(NativeToolCall("1", "exam_add", """{"a":4817,"b":2965}""")))
    private fun run(vararg turns: Any): ModelExam.Result = runBlocking {
        val queue = ArrayDeque(turns.toList())
        ModelExam.run(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                when (val next = queue.removeFirst()) { is Exception -> throw next; else -> next as ModelTurn }
        }, "R1")
    }

    @Test fun aModelThatUsesTheToolAndAnswersInArabicPasses() =
        assertEquals(ModelExam.Result.PASSED, run(good, ModelTurn("```json\n{\"answer\":\"المجموع 7782 R1\"}\n```")))

    @Test fun ignoringTheToolOrChangingItsValuesFails() {
        assertEquals(ModelExam.Result.NO_TOOLS, run(ModelTurn("{\"answer\":\"7782\"}")))
        val changed = NativeToolCall("1", "exam_add", """{"a":1,"b":2}""")
        assertEquals(ModelExam.Result.NO_TOOLS, run(good.copy(toolCalls = listOf(changed))))
        assertEquals(ModelExam.Result.NO_TOOLS, run(IOException("Backup HTTP 400: tools are not supported")))
    }

    @Test fun theResultMustComeFromTheToolInArabicAndInEaglesFormat() {
        assertEquals(ModelExam.Result.WRONG_ANSWER, run(good, ModelTurn("{\"answer\":\"المجموع 7782\"}")))
        assertEquals(ModelExam.Result.WRONG_ANSWER, run(good, ModelTurn("{\"answer\":\"Sum 7782 R1\"}")))
        assertEquals(ModelExam.Result.WRONG_ANSWER, run(good, ModelTurn("المجموع 7782 R1")))
    }

    @Test fun failuresAreNamed() {
        assertEquals(ModelExam.Result.BAD_KEY, run(IOException("Backup HTTP 401: no")))
        assertEquals(ModelExam.Result.NO_ROUTE, run(IOException("Backup HTTP 404")))
        assertEquals(ModelExam.Result.LIMIT, run(IOException("Backup HTTP 429")))
        assertEquals(ModelExam.Result.UNREACHABLE, run(java.net.UnknownHostException("x")))
        assertEquals(ModelExam.Result.BUDGET, run(ProviderFailure.Unavailable("budget")))
    }

    @Test fun aWebPageInsteadOfAServiceIsUnreachable() =
        assertEquals(ModelExam.Result.UNREACHABLE, run(org.json.JSONException("<html>")))

    @Test fun thePictureTestNeedsTheRightNumber() = runBlocking {
        suspend fun sees(answer: Any) = ModelExam.sees(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                assertEquals("data:image/png;base64,QQ==", messages.getJSONObject(0).getJSONArray("content")
                    .getJSONObject(1).getJSONObject("image_url").getString("url"))
                return if (answer is Exception) throw answer else ModelTurn(answer as String)
            }
        }, "QQ==", "48213")
        assertEquals(true, sees("48 213"))
        assertEquals(false, sees("48214"))
        listOf("148213", "482131", "48213 or 48214").forEach { assertEquals(it, false, sees(it)) }
        assertEquals(false, sees(IOException("Backup HTTP 400: no images")))
    }

    @Test fun theSumMustBeRightInAnyDigits() {
        assertEquals(ModelExam.Result.WRONG_ANSWER, run(good, ModelTurn("{\"answer\":\"المجموع 7781 R1\"}")))
        assertEquals(ModelExam.Result.PASSED, run(good, ModelTurn("{\"answer\":\"المجموع ٧٬٧٨٢ R1\"}")))
        assertEquals(ModelExam.Result.PASSED, run(good, ModelTurn("{\"answer\":\"المجموع 7,782 والرمز R1\"}")))
    }

    @Test fun aWrongNumberThatContainsTheRightDigitsFails() {
        fun answer(sum: String) = run(good, ModelTurn("{\"answer\":\"المجموع $sum والرمز R1\"}"))
        listOf("17782", "77820", "١٧٧٨٢", "17,782", "7,782,000", "7782.5", "-7782", "7 7 8 2", "77 82",
            "7782 أو 7783").forEach { assertEquals(it, ModelExam.Result.WRONG_ANSWER, answer(it)) }
        listOf("7782", "٧٧٨٢", "7,782", "٧٬٧٨٢", "7.782", "7 782", "4817 + 2965 = 7782", "7782.")
            .forEach { assertEquals(it, ModelExam.Result.PASSED, answer(it)) }
    }
}
