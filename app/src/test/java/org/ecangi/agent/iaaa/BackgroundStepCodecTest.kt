package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundStepCodecTest {
    @Test fun whatIsSavedIsReadBackWhole() {
        val quote = BackgroundTaskStore.Citation("A quote.", "A quote.", "source")
        val steps = listOf(
            BackgroundTaskStore.Step("a", "one", BackgroundTaskStore.StepState.COMPLETED, listOf(quote), 2, 7,
                "Found.", "{}"),
            BackgroundTaskStore.Step("b", "two", own = false))
        assertEquals(steps, BackgroundStepCodec.decode(JSONArray(BackgroundStepCodec.encode(steps).toString())))
    }

    @Test fun aStepSavedByAnOlderVersionIsHisAndHasNoText() {
        val old = BackgroundStepCodec.decode(JSONArray("""[{"id":"a","instruction":"one","state":"COMPLETED","discarded":0,"completedAt":5,
            "citations":[{"text":"A quote.","quote":"A quote.","sourceId":"s"}]}]""")).single()
        assertTrue(old.own)
        assertNull(old.verification)
        assertEquals("A quote.", old.answer)
    }
}
