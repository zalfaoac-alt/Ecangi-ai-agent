package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTextsTest {
    @Test fun theModelIsOfferedExactlyTheChangesThatWork() {
        val op = JSONObject(DocumentTexts.EDIT_INPUT).getJSONObject("properties").getJSONObject("edits")
            .getJSONObject("items").getJSONObject("properties").getJSONObject("op").getJSONArray("enum")
        assertEquals(DocumentChange.OPS, (0 until op.length()).map(op::getString))
        DocumentChange.OPS.forEach { assertTrue(it in DocumentTexts.EDIT) }
        JSONObject(DocumentTexts.CREATE_INPUT); JSONObject(DocumentTexts.OPEN_INPUT)
    }
}
