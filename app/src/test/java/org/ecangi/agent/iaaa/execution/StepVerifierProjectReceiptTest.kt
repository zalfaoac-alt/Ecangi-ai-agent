package org.ecangi.agent.iaaa.execution

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StepVerifierProjectReceiptTest {
    @Test fun projectReceiptsCannotTurnInvalidTypesOrOtherProjectIntoVerifiedMutation() {
        val args = JSONObject().put("op", "state").put("name", "Synthetic A").put("state", "Ready")
        val malformed = listOf(
            """{"project":42,"ok":"true"}""",
            """{"saved":true}""",
            """{"project":"Synthetic B","ok":true}""",
            """{"project":"Synthetic A","ok":true,"success":false}"""
        )
        for (receipt in malformed) {
            assertFalse(receipt, StepVerifier.verify("project_update", true, receipt, args).verified)
        }
        assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("project_update", true,
            """{"project":"Synthetic A","ok":true}""", args).status)
    }
}
